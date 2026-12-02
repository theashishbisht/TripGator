import SwiftUI

@main
struct TripGatorApp: App {
    @StateObject private var link = PodLink()

    var body: some Scene {
        WindowGroup {
            PodView()
                .environmentObject(link)
                .onAppear { link.start() }
        }
    }
}
