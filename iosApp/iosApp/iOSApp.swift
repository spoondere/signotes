import SwiftUI
import Shared

@main
struct iOSApp: App {
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            ContentView()
                .ignoresSafeArea(.keyboard)
        }
        .onChange(of: scenePhase) { _, phase in
            // Write unsaved ink when the app goes to the background.
            if phase == .background || phase == .inactive {
                MainViewControllerKt.saveNow()
            }
        }
    }
}
