import SwiftUI

extension ConnectionState {
    var tint: Color {
        switch self {
        case .connected: .green
        case .starting, .waitingForPhone, .handshaking: .orange
        case .failed: .red
        case .idle: .secondary
        }
    }
}

/// A small status dot that pulses while a connection attempt is in progress.
struct ConnectionDot: View {
    let state: ConnectionState

    var body: some View {
        Circle()
            .fill(state.tint)
            .frame(width: 8, height: 8)
            .opacity(state.isInProgress ? 0.6 : 1)
            .animation(state.isInProgress ? .easeInOut(duration: 0.8).repeatForever() : .default,
                       value: state.isInProgress)
    }
}

struct PlaceholderView: View {
    let title: String
    let subtitle: String
    let icon: String

    var body: some View {
        ContentUnavailableView {
            Label(title, systemImage: icon)
        } description: {
            Text(subtitle)
        }
        .navigationTitle(title)
    }
}
