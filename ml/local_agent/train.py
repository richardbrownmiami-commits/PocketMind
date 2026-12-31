#!/usr/bin/env python3
"""Train PocketMind's small intent recognizer and export a CPU-only TFLite model.

Input features are a fixed bag-of-words vector so Android does not need a tokenizer
runtime or Select TF Ops. The Kotlin side uses the exact vocabulary emitted here.
"""
import json
import os
import re
from collections import Counter
from pathlib import Path

import numpy as np
import tensorflow as tf
from sklearn.model_selection import train_test_split
from sklearn.metrics import classification_report, accuracy_score

ROOT = Path(__file__).resolve().parent
DATA = ROOT / "training_data.jsonl"
OUTPUT = Path(os.environ.get("POCKETMIND_MODEL_OUTPUT", ROOT.parent.parent / "app/src/main/assets/local_agent"))
SEED = 41
MAX_VOCAB = 1200
TOKEN_RE = re.compile(r"[a-z0-9']+")

def tokenize(text):
    return TOKEN_RE.findall(text.lower())

def main():
    tf.keras.utils.set_random_seed(SEED)
    records = [json.loads(line) for line in DATA.read_text(encoding="utf-8").splitlines() if line.strip()]
    if len(records) < 80:
        raise SystemExit("Training data is too small; expected at least 80 labelled examples.")
    labels = sorted({row["label"] for row in records})
    required = {"CALLS", "SMS", "NOTIFICATIONS", "INBOX_SUMMARY", "NONE"}
    if set(labels) != required:
        raise SystemExit(f"Expected exactly {sorted(required)} labels, got {labels}")
    texts = [str(row["text"]).strip() for row in records]
    if any(not text for text in texts):
        raise SystemExit("Training data contains an empty utterance.")

    train_texts, test_texts, train_labels, test_labels = train_test_split(
        texts, [labels.index(row["label"]) for row in records],
        test_size=0.20, random_state=SEED, stratify=[row["label"] for row in records]
    )
    counts = Counter(token for text in train_texts for token in tokenize(text))
    vocabulary = [token for token, _ in counts.most_common(MAX_VOCAB)]
    token_index = {token: index for index, token in enumerate(vocabulary)}

    def encode(items):
        matrix = np.zeros((len(items), len(vocabulary)), dtype=np.float32)
        for row_index, text in enumerate(items):
            for token in set(tokenize(text)):
                index = token_index.get(token)
                if index is not None:
                    matrix[row_index, index] = 1.0
        return matrix

    x_train, x_test = encode(train_texts), encode(test_texts)
    y_train = tf.keras.utils.to_categorical(train_labels, num_classes=len(labels))
    y_test = tf.keras.utils.to_categorical(test_labels, num_classes=len(labels))

    model = tf.keras.Sequential([
        tf.keras.layers.Input(shape=(len(vocabulary),), dtype=tf.float32, name="token_features"),
        tf.keras.layers.Dense(32, activation="relu", kernel_regularizer=tf.keras.regularizers.l2(0.001)),
        tf.keras.layers.Dropout(0.30),
        tf.keras.layers.Dense(len(labels), activation="softmax", name="intent_scores")
    ])
    model.compile(optimizer=tf.keras.optimizers.Adam(learning_rate=0.003),
                  loss="categorical_crossentropy", metrics=["accuracy"])
    model.fit(x_train, y_train, validation_split=0.15, epochs=100, batch_size=16,
              callbacks=[tf.keras.callbacks.EarlyStopping(monitor="val_loss", patience=8,
                                                           restore_best_weights=True)],
              verbose=2)
    probabilities = model.predict(x_test, verbose=0)
    predicted = probabilities.argmax(axis=1)
    accuracy = float(accuracy_score(test_labels, predicted))
    print(f"Holdout accuracy: {accuracy:.3f}")
    print(classification_report(test_labels, predicted, labels=list(range(len(labels))),
                                target_names=labels, zero_division=0))

    # Convert a concrete serving function instead of the Keras model wrapper.
    @tf.function(input_signature=[
        tf.TensorSpec(shape=[1, len(vocabulary)], dtype=tf.float32, name="token_features")
    ])
    def serve(token_features):
        return model(token_features, training=False)

    concrete = serve.get_concrete_function()
    converter = tf.lite.TFLiteConverter.from_concrete_functions([concrete], model)
    converter.optimizations = [tf.lite.Optimize.DEFAULT]
    model_bytes = converter.convert()
    OUTPUT.mkdir(parents=True, exist_ok=True)
    (OUTPUT / "model.tflite").write_bytes(model_bytes)
    (OUTPUT / "vocabulary.json").write_text(json.dumps(vocabulary, ensure_ascii=False), encoding="utf-8")
    (OUTPUT / "labels.json").write_text(json.dumps(labels), encoding="utf-8")
    (OUTPUT / "model_info.json").write_text(json.dumps({
        "format": 1, "input": "binary_bag_of_words", "vocabulary_size": len(vocabulary),
        "labels": labels, "confidence_threshold": 0.78, "holdout_accuracy": round(accuracy, 4),
        "training_examples": len(records), "tensorflow_version": tf.__version__
    }, indent=2) + "\n", encoding="utf-8")
    print(f"Exported {len(model_bytes)} bytes to {OUTPUT}")

if __name__ == "__main__":
    main()
