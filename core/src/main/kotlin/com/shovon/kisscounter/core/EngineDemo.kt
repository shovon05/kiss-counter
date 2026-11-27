package com.shovon.kisscounter.core

/**
 * Runnable CLI demonstration of [SimpleKissEngine] using [MockAudioInputSource].
 */
fun main() {
    println("=== Kiss Engine Demo Start ===")

    val audioSource = MockAudioInputSource()
    val detector = KissDetector()
    val engine = SimpleKissEngine(audioSource, detector)

    engine.setOnEngineStateChangedListener { newState ->
        println("[Engine State] -> $newState")
    }

    engine.setOnKissDetectedListener { event ->
        println(
            "Kiss Detected! count=${event.count}, " +
                "confidence=${"%.2f".format(event.confidence)}, " +
                "duration=${event.durationMillis}ms"
        )
    }

    engine.setOnErrorListener { error ->
        System.err.println("[Engine Error] ${error.code}: ${error.message}")
    }

    engine.start()

    println("Testing ambient silence...")
    audioSource.emitSilence(frameCount = 10)

    println("Testing low-frequency speech (should be rejected)...")
    audioSource.emitSpeech(durationMs = 500L)

    println("Testing kiss #1...")
    audioSource.emitKiss()

    println("Testing immediate double-count during 500ms cooldown (should be ignored)...")
    audioSource.emitKiss()

    println("Waiting past cooldown and testing kiss #2...")
    audioSource.emitSilence(frameCount = 30) // 600 ms
    audioSource.emitKiss()

    engine.flushPendingFramesForTest()
    println("Final Kiss Count: ${engine.getKissCount()}")

    engine.stop()
    println("=== Kiss Engine Demo Finished ===")
}
