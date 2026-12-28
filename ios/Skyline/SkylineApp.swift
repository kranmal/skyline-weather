import SwiftUI
import UserNotifications
import WidgetKit

@main
struct SkylineApp: App {
    @UIApplicationDelegateAdaptor private var delegate: Delegate
    @Environment(\.scenePhase) private var phase

    var body: some Scene {
        WindowGroup {
            AppView(model: delegate.model)
                .onOpenURL { delegate.open($0) }
                .task(id: phase) {
                    guard phase == .active else { return }
                    while !Task.isCancelled {
                        delegate.model.tick()
                        try? await Task.sleep(for: .seconds(60))
                    }
                }
        }
        .onChange(of: phase) { _, now in
            guard now == .background else { return }
            // The place, the forecast or Keith's manners may have changed while the app was open.
            WidgetCenter.shared.reloadAllTimelines()
            Task { await Checks.keepGoing() }
        }
        .backgroundTask(.appRefresh(Checks.id)) {
            await Checks.keepGoing()
            await Checks.run()
        }
    }
}

@MainActor final class Delegate: NSObject, UIApplicationDelegate, @preconcurrency UNUserNotificationCenterDelegate {
    let model = Model()

    func application(_ app: UIApplication, didFinishLaunchingWithOptions options: [UIApplication.LaunchOptionsKey: Any]?) -> Bool {
        UNUserNotificationCenter.current().delegate = self
        return true
    }

    func userNotificationCenter(_ c: UNUserNotificationCenter, willPresent n: UNNotification) async -> UNNotificationPresentationOptions { [.banner, .list, .sound] }

    func userNotificationCenter(_ c: UNUserNotificationCenter, didReceive r: UNNotificationResponse) async {
        let info = r.notification.request.content.userInfo
        if let place = info["place"] as? String, let to = (info["screen"] as? String).flatMap(Screen.init) { model.open(place, to) }
    }

    /// From a widget: skyline://open?place=ID&tab=today
    func open(_ url: URL) {
        let items = URLComponents(url: url, resolvingAgainstBaseURL: false)?.queryItems ?? []
        func value(_ name: String) -> String? { items.first { $0.name == name }?.value }
        model.open(value("place") ?? "", value("tab").flatMap(Screen.init) ?? .today)
    }
}
