import AVFoundation
import AmApp
import SwiftUI

private struct ImportSearch: View {
    let icon: ImageVector
    let query: String
    let prompt: String
    let busy: Bool
    let type: (String) -> Void

    var body: some View {
        HStack(spacing: 10) {
            Icon(icon, 22, Am.HomeMid)
            TextField("", text: Binding(get: { query }, set: { type($0) }), prompt: label(prompt, 16, Am.HomeDim))
                .font(UiType.font(16)).foregroundStyle(Am.Navy).tint(Am.Accent).autocorrectionDisabled().wide()
            if busy { Spinner().frame(width: 18, height: 18) }
        }
        .padding(.horizontal, 14).frame(height: 48).background(Am.Card).rounded(14).padding(.top, 12)
    }
}

private struct ImportNote: View {
    let problem: String?
    let hint: String
    let site: String
    let address: String
    @Environment(\.openURL) private var openURL

    var body: some View {
        HStack(spacing: 0) {
            label(problem ?? hint, 12, problem == nil ? Am.HomeDim : Am.Accent).wide(.leading)
            Press(site, action: { if let url = URL(string: address) { openURL(url) } }) { label(site, 12, Am.Navy).lineLimit(1).padding(8) }
        }
        .padding(.vertical, 8)
    }
}

private struct AddPill: View {
    let busy: Bool

    var body: some View {
        ZStack {
            Am.Accent
            if busy { Spinner().frame(width: 18, height: 18) } else { label(tr(R.dafont_add), 13, Am.OnAccent).lineLimit(1) }
        }
        .frame(height: 34).rounded(17)
    }
}

@Observable private final class SoundPlayer: NSObject, AVAudioPlayerDelegate {
    var playing: String?
    @ObservationIgnored private var player: AVAudioPlayer?

    func toggle(_ sound: String, _ path: String) {
        let same = playing == sound
        stop()
        if same { return }
        try? AVAudioSession.sharedInstance().setCategory(.playback)
        guard let made = try? AVAudioPlayer(contentsOf: URL(fileURLWithPath: path)) else { return }
        made.delegate = self
        player = made
        if made.play() { playing = sound }
    }

    func stop() {
        player?.stop()
        player = nil
        playing = nil
    }

    func audioPlayerDidFinishPlaying(_ player: AVAudioPlayer, successfully flag: Bool) { stop() }
}

struct SoundLibraryScreen: View {
    let state: EditorState
    let close: () -> Void
    @State private var player = SoundPlayer()

    var body: some View {
        Hosted(make: { SoundLibraryHost(state: state) }, stop: { player.stop(); $0.stop() }) { host in
            let search = host.search
            ToolSheet(tr(R.sound_library), back: close, bottom: { EmptyView() }, content: {
                ImportSearch(icon: ChromeIcons.shared.AudioTab, query: search.query, prompt: tr(R.sound_library_search), busy: search.busy) { search.type(text: $0) }
                ImportNote(problem: search.problem, hint: tr(R.sound_library_hint), site: "myinstants.com", address: host.site)
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 280), spacing: 10)], spacing: 8) {
                    ForEach(search.found, id: \.url) { sound in card(host, sound) }
                }
                if search.more { Spinner().frame(height: 56).wide().onAppear { search.loadMore() } }
                if !search.busy && !search.more && search.found.isEmpty {
                    label(tr(search.failed ? R.sound_library_failed : R.sound_library_empty), 15, Am.HomeDim).multilineTextAlignment(.center).padding(24).wide()
                }
                Color.clear.frame(height: 16)
            })
        }
    }

    private func card(_ host: SoundLibraryHost, _ sound: SoundItem) -> some View {
        let search = host.search, playing = player.playing == sound.url
        return HStack(spacing: 12) {
            Press("\(tr(playing ? R.play_pause : R.play_play)), \(sound.name)", scale: 1, action: { host.hear(sound: sound) { player.toggle(sound.url, $0) } }) {
                HStack(spacing: 12) {
                    ZStack {
                        Circle().fill(playing ? Am.Accent : Am.HomeLine)
                        if search.fetching == sound.url { Spinner().frame(width: 18, height: 18) }
                        else { Icon(playing ? ChromeIcons.shared.Pause : ChromeIcons.shared.Play, 18, playing ? Am.OnAccent : Am.Navy) }
                    }
                    .frame(width: 40, height: 40)
                    label(sound.name, 14, Am.Navy).lineLimit(2).wide(.leading)
                }
            }
            Press("\(tr(R.dafont_add)), \(sound.name)", enabled: search.adding == nil, action: { player.stop(); search.add(sound: sound) }) { AddPill(busy: search.adding == sound.url).frame(width: 76) }
        }
        .padding(.horizontal, 10).frame(height: 60).background(Am.Card).rounded(14)
    }
}

struct PinImportScreen: View {
    let state: EditorState
    let close: () -> Void

    var body: some View {
        Hosted(make: { PinImportHost(state: state) }, stop: { $0.stop() }) { host in
            let search = host.search
            ToolSheet(tr(R.pin_import), back: close, bottom: { EmptyView() }, content: {
                ImportSearch(icon: HomeIcons.shared.Pin, query: search.query, prompt: tr(R.pin_import_search), busy: search.busy) { search.type(text: $0) }
                ImportNote(problem: search.problem, hint: tr(R.pin_import_hint), site: "pinterest.com", address: host.site)
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 148), spacing: 10)], spacing: 10) {
                    ForEach(search.found, id: \.id) { pin in card(host, pin) }
                }
                if search.more { Spinner().frame(height: 56).wide().id(search.pagesLoaded).onAppear { search.loadMore() } }
                if !search.busy && !search.more && search.found.isEmpty {
                    label(tr(search.query.trimmingCharacters(in: .whitespaces).isEmpty ? R.pin_import_about : search.failed ? R.pin_import_failed : R.pin_import_empty), 15, Am.HomeDim)
                        .multilineTextAlignment(.center).padding(24).wide()
                }
                Color.clear.frame(height: 16)
            })
        }
    }

    private func card(_ host: PinImportHost, _ pin: PinItem) -> some View {
        let search = host.search
        _ = host.pictureRevision
        return Press("\(tr(R.dafont_add)), \(pin.title)", enabled: search.adding == nil, scale: 1, action: { search.add(pin: pin) }) {
            VStack(alignment: .leading, spacing: 0) {
                ZStack {
                    Am.HomeLine
                    if let picture = host.picture(pin: pin)?.picture() { Image(uiImage: picture).resizable().scaledToFill() }
                    else { Icon(HomeIcons.shared.Pin, 32, Am.HomeMid) }
                }
                .frame(height: 168).wide().clipped()
                .overlay(alignment: .topTrailing) {
                    if pin.video { Icon(ChromeIcons.shared.Play, 14, .white).frame(width: 28, height: 28).background(.black.opacity(0.7), in: Circle()).padding(8).accessibilityLabel(tr(R.downloader_kind_video)) }
                }
                VStack(alignment: .leading, spacing: 0) {
                    label(pin.title.isEmpty ? "Pinterest" : pin.title, 14, Am.Navy).bold().lineLimit(1)
                    label(pin.author, 12, Am.HomeDim).lineLimit(1)
                    AddPill(busy: search.adding == pin.id).padding(.top, 8)
                }
                .padding(10)
            }
            .background(Am.Card).rounded(14)
        }
    }
}

struct FontImportScreen: View {
    let state: EditorState
    let close: () -> Void

    var body: some View {
        let library = state.engine.fonts ?? FontLibrary(context: Desk.shared.context)
        ToolSheet(tr(R.font_importer), scrollable: false, back: close, bottom: { EmptyView() }, content: {
            FontBrowser(library: library, onlyDaFont: true, select: { WebImportKt.useImportedFont(state: state, library: library, name: $0) }, close: close).rounded(14).padding(.vertical, 12)
        })
    }
}
