import AmApp
import SwiftUI

struct ModelCatalogScreen: View {
    let state: EditorState
    let close: () -> Void
    @Environment(\.openURL) private var openURL

    var body: some View {
        Hosted(make: { ModelCatalogHost(state: state) }, stop: { $0.stop() }) { host in
            ToolSheet(tr(R.model_catalog), back: close, bottom: { EmptyView() }, content: {
                search(host)
                HStack(spacing: 0) {
                    label(host.problem ?? tr(R.model_catalog_hint), 12, host.problem == nil ? Am.HomeDim : Am.Accent).wide(.leading)
                    Press("icosa.gallery", action: { if let url = URL(string: host.site) { openURL(url) } }) { label("icosa.gallery", 12, Am.Navy).lineLimit(1).padding(8) }
                }
                .padding(.vertical, 8)
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 148), spacing: 10)], spacing: 10) {
                    ForEach(host.found, id: \.id) { model in card(host, model) }
                }
                if host.more { Spinner().frame(height: 56).wide().onAppear { host.loadMore() } }
                if !host.busy && !host.more && host.found.isEmpty {
                    label(tr(host.failed ? R.model_catalog_failed : R.model_catalog_empty), 15, Am.HomeDim).multilineTextAlignment(.center).padding(24).wide()
                }
                Color.clear.frame(height: 16)
            })
        }
    }

    private func search(_ host: ModelCatalogHost) -> some View {
        HStack(spacing: 10) {
            Icon(ChromeIcons.shared.Model3d, 22, Am.HomeMid)
            TextField("", text: Binding(get: { host.query }, set: { host.type(text: $0) }), prompt: label(tr(R.model_catalog_search), 16, Am.HomeDim))
                .font(UiType.font(16)).foregroundStyle(Am.Navy).tint(Am.Accent).autocorrectionDisabled().wide()
            if host.busy { Spinner().frame(width: 18, height: 18) }
        }
        .padding(.horizontal, 14).frame(height: 48).background(Am.Card).rounded(14).padding(.top, 12)
    }

    private func card(_ host: ModelCatalogHost, _ model: CatalogModel) -> some View {
        let busy = host.adding == model.id
        _ = host.pictureRevision
        return Press("\(tr(R.dafont_add)), \(model.name)", enabled: host.adding == nil, scale: 1, action: { host.add(model: model) }) {
            VStack(alignment: .leading, spacing: 0) {
                ZStack {
                    Am.HomeLine
                    if let picture = host.picture(model: model)?.picture() { Image(uiImage: picture).resizable().scaledToFill() }
                    else { Icon(ChromeIcons.shared.Model3d, 32, Am.HomeMid) }
                }
                .frame(height: 112).wide().clipped()
                VStack(alignment: .leading, spacing: 0) {
                    label(model.name, 14, Am.Navy).bold().lineLimit(1)
                    label(model.credit, 12, Am.HomeDim).lineLimit(1)
                    ZStack {
                        Am.Accent
                        if busy { Spinner().frame(width: 18, height: 18) } else { label(tr(R.dafont_add), 13, Am.OnAccent).lineLimit(1) }
                    }
                    .frame(height: 34).rounded(17).padding(.top, 8)
                }
                .padding(10)
            }
            .background(Am.Card).rounded(14)
        }
    }
}
