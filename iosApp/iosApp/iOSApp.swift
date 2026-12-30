import SwiftUI
import Shared

@main
struct iOSApp: App {
    init() {
        // Background task handlers are only accepted until the app has finished launching.
        ReminderBackgroundKt.registerReminderBackground()
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
        }
    }
}