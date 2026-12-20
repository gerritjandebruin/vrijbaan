import AVFoundation
import UserNotifications

/**
 * Brengt een Alert over: uitgesproken (muziek gaat even zachter, zoals bij een navigatie-app) en als
 * melding, zodat je hem ook ziet als een navigatie-app in beeld is of het scherm uit staat.
 */
@MainActor
final class Announcer: NSObject, AVSpeechSynthesizerDelegate {
    private let synthesizer = AVSpeechSynthesizer()
    private let voice = AVSpeechSynthesisVoice(language: "nl-NL")

    override init() {
        super.init()
        synthesizer.delegate = self
    }

    /// Vraagt toestemming voor meldingen; zonder toestemming blijft alleen de stem over.
    func requestPermission() {
        UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound]) { _, _ in }
    }

    func announce(_ alert: Alert, speak: Bool) {
        let content = UNMutableNotificationContent()
        content.title = alert.title
        content.sound = speak ? nil : .default
        let request = UNNotificationRequest(identifier: "vrijbaan-alert", content: content, trigger: nil)
        UNUserNotificationCenter.current().add(request)

        guard speak else { return }
        let session = AVAudioSession.sharedInstance()
        try? session.setCategory(.playback, mode: .voicePrompt, options: [.duckOthers, .interruptSpokenAudioAndMixWithOthers])
        try? session.setActive(true)
        let utterance = AVSpeechUtterance(string: alert.spoken)
        utterance.voice = voice
        synthesizer.stopSpeaking(at: .immediate)
        synthesizer.speak(utterance)
    }

    func stop() {
        synthesizer.stopSpeaking(at: .immediate)
        UNUserNotificationCenter.current().removeDeliveredNotifications(withIdentifiers: ["vrijbaan-alert"])
    }

    nonisolated func speechSynthesizer(_ synthesizer: AVSpeechSynthesizer, didFinish utterance: AVSpeechUtterance) {
        // Muziek weer op volle sterkte.
        try? AVAudioSession.sharedInstance().setActive(false, options: .notifyOthersOnDeactivation)
    }
}
