# PocketMind Local Agent intent model (experimental)

This experiment teaches PocketMind to recognize alternate phrasings for **existing**
local read operations. It does not generate answers, invent SQL, or add new database
capabilities. A prediction is mapped to an existing `LocalIntentKind`; Kotlin still
extracts slots and `LocalAnswerEngine` still executes the existing typed ToolRegistry
queries and formats the returned data.

## Labels

- `CALLS`
- `SMS`
- `NOTIFICATIONS`
- `INBOX_SUMMARY`
- `NONE` (general conversation, advice, commands, definitions, and unsupported requests)

Calculations remain handled by the existing Kotlin calculation parser. The model is
only consulted when the existing parser does not recognize a request, Local Agent is
enabled, and the database session is active.

## Training

`training_data.jsonl` is a synthetic, reviewable starter dataset based on the current
`LocalQuestionParser` capabilities. Run:

```bash
python -m pip install numpy==1.26.4 scikit-learn==1.5.2 tensorflow-cpu==2.16.2
python ml/local_agent/train.py
```

The script creates `model.tflite`, `vocabulary.json`, `labels.json`, and
`model_info.json` under `app/src/main/assets/local_agent/`. The dedicated
`Train PocketMind Local Agent model` workflow does this on the experiment branch and
commits the generated assets. It does not assemble an APK.

The model uses a binary bag-of-words input and standard Dense/Relu/Softmax operators.
No tokenizer library, Select TF Ops, network access, or cloud inference is required at
runtime. It is intentionally small and CPU-only for the ARMv7a target.

## Safety and rollout

- Local Agent defaults **off** and is independently switchable in Chat.
- The existing DB-session switch remains a separate privacy gate. Local device data
  is queried only while that session is active.
- Confidence below 0.78, `NONE`, missing/corrupt model assets, or inference errors
  fall back to the existing parser/provider flow.
- The classifier only chooses among existing read intents. It cannot construct SQL,
  call tools, mutate data, or bypass confirmation.
- Training data is synthetic; holdout metrics are only a smoke check. Add reviewed
  paraphrases and adversarial negative examples before treating accuracy as meaningful.
- Verify inference speed, memory, and packaging on a physical Android 11 ARMv7 device
  before shipping. No device benchmark is implied by this experiment.
