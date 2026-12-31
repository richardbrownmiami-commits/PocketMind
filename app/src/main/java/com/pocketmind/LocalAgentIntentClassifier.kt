package com.pocketmind

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import org.tensorflow.lite.Interpreter
import java.io.Closeable
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * Small offline intent classifier. It can only select an existing read-only LocalIntentKind;
 * all slot extraction, query planning, SQL access and answer formatting remain in Kotlin.
 */
class LocalAgentIntentClassifier private constructor(
    private val interpreter: Interpreter,
    private val vocabulary: Map<String, Int>,
    private val labels: List<String>,
    private val confidenceThreshold: Float
) : Closeable {

    @Synchronized
    fun classify(text: String): LocalIntentKind? {
        if (text.isBlank() || text.length > 4000) return null
        return runCatching {
            val features = Array(1) { vectorize(text, vocabulary) }
            // Abstain when the utterance has too little overlap with the reviewed training vocabulary.
            if (features[0].count { it > 0f } < 2) return null
            val scores = Array(1) { FloatArray(labels.size) }
            interpreter.run(features, scores)
            val bestIndex = scores[0].indices.maxByOrNull { scores[0][it] } ?: return null
            if (scores[0][bestIndex] < confidenceThreshold) return null
            when (labels[bestIndex]) {
                "CALLS" -> LocalIntentKind.CALLS
                "SMS" -> LocalIntentKind.SMS
                "NOTIFICATIONS" -> LocalIntentKind.NOTIFICATIONS
                "INBOX_SUMMARY" -> LocalIntentKind.INBOX_SUMMARY
                // NONE and any future unknown label intentionally do not route to device data.
                else -> null
            }
        }.getOrNull()
    }

    @Synchronized
    override fun close() {
        interpreter.close()
    }

    companion object {
        private val tokenPattern = Regex("[a-z0-9']+")

        fun load(context: Context): LocalAgentIntentClassifier? = runCatching {
            val vocabularyJson = context.assets.open("local_agent/vocabulary.json")
                .bufferedReader(Charsets.UTF_8).use { it.readText() }
            val labelsJson = context.assets.open("local_agent/labels.json")
                .bufferedReader(Charsets.UTF_8).use { it.readText() }
            val infoJson = context.assets.open("local_agent/model_info.json")
                .bufferedReader(Charsets.UTF_8).use { it.readText() }
            val vocabularyArray = JSONArray(vocabularyJson)
            val vocabulary = buildMap(vocabularyArray.length()) {
                for (index in 0 until vocabularyArray.length()) {
                    put(vocabularyArray.getString(index), index)
                }
            }
            val labelsArray = JSONArray(labelsJson)
            val labels = (0 until labelsArray.length()).map { labelsArray.getString(it) }
            require(vocabulary.isNotEmpty() && labels.isNotEmpty()) { "Local Agent metadata is empty" }
            val info = JSONObject(infoJson)
            require(info.optInt("format") == 1) { "Unsupported Local Agent model format" }
            require(info.optInt("vocabulary_size") == vocabulary.size) { "Local Agent vocabulary mismatch" }
            require(info.optJSONArray("labels")?.let { metadata ->
                metadata.length() == labels.size && (0 until labels.size).all { metadata.optString(it) == labels[it] }
            } == true) { "Local Agent labels mismatch" }

            val modelBytes = context.assets.open("local_agent/model.tflite").use { it.readBytes() }
            require(modelBytes.isNotEmpty()) { "Local Agent model is empty" }
            val modelBuffer = ByteBuffer.allocateDirect(modelBytes.size).order(ByteOrder.nativeOrder())
            modelBuffer.put(modelBytes)
            modelBuffer.rewind()
            val interpreter = Interpreter(modelBuffer, Interpreter.Options().setNumThreads(2))
            val inputShape = interpreter.getInputTensor(0).shape()
            val outputShape = interpreter.getOutputTensor(0).shape()
            require(inputShape.contentEquals(intArrayOf(1, vocabulary.size))) { "Unexpected Local Agent input shape" }
            require(outputShape.contentEquals(intArrayOf(1, labels.size))) { "Unexpected Local Agent output shape" }
            LocalAgentIntentClassifier(
                interpreter, vocabulary, labels,
                info.optDouble("confidence_threshold", 0.78).toFloat().coerceIn(0.5f, 0.99f)
            )
        }.getOrNull()

        internal fun vectorize(text: String, vocabulary: Map<String, Int>): FloatArray {
            val result = FloatArray(vocabulary.size)
            val tokens = tokenPattern.findAll(text.lowercase(Locale.ROOT)).map { it.value }.toList()
            val features = tokens + tokens.zipWithNext().map { (left, right) -> left + "__" + right }
            features.forEach { token ->
                vocabulary[token]?.let { index -> result[index] = 1f }
            }
            return result
        }
    }
}
