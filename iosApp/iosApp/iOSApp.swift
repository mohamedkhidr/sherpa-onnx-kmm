import SwiftUI
import Shared

@main
struct iOSApp: App {
    init() {
        // Register native SherpaOnnx.xcframework bridge at launch
        AppleSherpaBridge.shared.register(nativeBridge: SherpaOnnxSwiftBridge())
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
        }
    }
}
