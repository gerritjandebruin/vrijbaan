import ActivityKit
import Foundation

/**
 * Start, werkt bij en stopt de Live Activity. Starten kan alleen terwijl de app in beeld is; daarna werkt
 * de app hem op de achtergrond bij zolang hij meerijdt (achtergrondmodus locatie).
 */
@MainActor
final class LiveActivityController {
    private var activity: Activity<VrijbaanActivityAttributes>?
    private var lastState: VrijbaanActivityAttributes.ContentState?

    var isAvailable: Bool { ActivityAuthorizationInfo().areActivitiesEnabled }

    func update(_ state: VrijbaanActivityAttributes.ContentState) {
        guard AppSettings.liveActivity, isAvailable else {
            end()
            return
        }
        // Een vorige rit die nog openstaat (app gestopt), opruimen of overnemen.
        if activity == nil, let existing = Activity<VrijbaanActivityAttributes>.activities.first {
            activity = existing
        }
        if state == lastState, activity != nil { return }
        lastState = state
        let content = ActivityContent(state: state, staleDate: Date().addingTimeInterval(5 * 60))
        if let activity, activity.activityState == .active || activity.activityState == .stale {
            Task { await activity.update(content) }
            return
        }
        activity = try? Activity.request(attributes: VrijbaanActivityAttributes(startedAt: Date()), content: content, pushType: nil)
    }

    func end() {
        lastState = nil
        let all = Activity<VrijbaanActivityAttributes>.activities
        activity = nil
        for running in all {
            Task { await running.end(nil, dismissalPolicy: .immediate) }
        }
    }
}
