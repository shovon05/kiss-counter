# Roadmap

This project was rebuilt cleanly from the ground up with a strict separation between the platform-agnostic core engine and the Android app layer.

Completed & current phases:
1. Repository reset & multi-module Gradle structure (`:core` + `:app`)
2. UI-agnostic core kiss-counting engine (`KissEngine`, `SimpleKissEngine`, `AudioInputSource`)
3. Real-time Android microphone capture & runtime permissions (`AndroidAudioInputSource`)
4. Zero-allocation acoustic feature extraction & stateful burst detector (`AcousticFeatureExtractor`, `KissDetector`)
5. Bounded producer-consumer threading, error handling, & lifecycle management
6. Personalized romantic Android gift UI (heart glow, floating hearts, haptics, milestones, sensitivity & persistence)
7. Comprehensive JUnit unit test suites, GitHub Actions APK CI, & documentation

Future ideas:
- Optional on-device TFLite classifier plug-in implementing the detector interface
- Home-screen widget showing today's & all-time kiss count
- Custom sound themes / celebration confetti modes
