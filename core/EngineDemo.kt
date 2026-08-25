package com.shovon.kisscounter.core ে

fun main() {
    println("=== Kiss Engine Demo Start ===")
    

    val audioSource = MockAudioInputSource()
    

    val detector = KissDetector(energyThreshold = 0.35f, cooldownMillis = 500)
    val engine = SimpleKissEngine(audioSource, detector)
    

    engine.onKissDetected = {
        println("✅ KISS DETECTED! Total count: ${engine.state.kissCount}")
    }
    

    engine.start()
    

    println("Testing low energy (silence/speech)...")
    val silenceFrame = FloatArray(1024) { 0.1f } ে
    audioSource.feedAudio(silenceFrame)
    

    println("Testing high energy (kiss sound)...")
    val kissFrame = FloatArray(1024) { 0.8f } 
    audioSource.feedAudio(kissFrame)
    
    engine.stop()
    println("=== Kiss Engine Demo Finished ===")
}
