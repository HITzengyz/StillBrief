import AppKit
import SwiftUI
import WidgetKit

typealias DispatchAction = @convention(c) (UnsafePointer<CChar>) -> Void

/// NSToolbar owns all title-bar controls. AppKit decides where the traffic lights,
/// full screen affordances and overflow menu belong at each window width.
@MainActor final class CalendarToolbar: NSObject, NSToolbarDelegate {
    static let shared = CalendarToolbar()
    private var send: DispatchAction?
    private weak var window: NSWindow?
    private var items: [String: NSToolbarItem] = [:]
    private let date = NSTextField(labelWithString: "")
    private let modes = NSSegmentedControl(labels: ["日", "周"], trackingMode: .selectOne, target: nil, action: nil)

    func attach(to window: NSWindow, action: @escaping DispatchAction) {
        self.window = window
        self.send = action
        self.items.removeAll()
        window.titleVisibility = .hidden
        window.toolbarStyle = .unified
        window.titlebarSeparatorStyle = .automatic
        let bar = NSToolbar(identifier: "StillBrief.Calendar")
        bar.displayMode = .iconOnly
        bar.delegate = self
        bar.allowsUserCustomization = false
        window.toolbar = bar
        Desktop.shared.send = { command in command.withCString { action($0) } }
    }

    func update(_ window: NSWindow, label: String, week: Bool, compact: Bool, locked: Bool) {
        guard window === self.window else { return }
        date.stringValue = label
        date.sizeToFit()
        modes.selectedSegment = week ? 1 : 0
        window.toolbar?.isVisible = !compact
        for item in items.values where item.itemIdentifier.rawValue != "date" {
            item.isEnabled = !locked
            (item.view as? NSControl)?.isEnabled = !locked
        }
    }

    func toolbarAllowedItemIdentifiers(_ toolbar: NSToolbar) -> [NSToolbarItem.Identifier] {
        toolbarDefaultItemIdentifiers(toolbar)
    }
    func toolbarDefaultItemIdentifiers(_ toolbar: NSToolbar) -> [NSToolbarItem.Identifier] {
        [.init("side"), .init("date"), .flexibleSpace, .init("prev"), .init("today"), .init("next"),
         .space, .init("mode"), .init("add"), .init("settings")]
    }

    func toolbar(_ toolbar: NSToolbar, itemForItemIdentifier id: NSToolbarItem.Identifier,
                 willBeInsertedIntoToolbar flag: Bool) -> NSToolbarItem? {
        let item = NSToolbarItem(itemIdentifier: id)
        item.autovalidates = false
        let labels = ["prev":"上一页","next":"下一页","today":"今天","side":"切换边栏","mode":"日或周",
                      "add":"新建计划","settings":"设置","date":"当前日期"]
        let icons = ["prev":"chevron.left","next":"chevron.right","side":"sidebar.left",
                     "add":"plus","settings":"gearshape"]
        let key = id.rawValue
        guard let name = labels[key] else { return nil }
        item.label = name
        item.paletteLabel = name
        item.toolTip = name
        switch key {
        case "date":
            date.font = .systemFont(ofSize: 16, weight: .semibold)
            date.setAccessibilityLabel("当前日期")
            date.stringValue = "息间"
            date.sizeToFit()
            item.view = date
            if #available(macOS 26.0, *) { item.isBordered = false; item.isNavigational = true }
        case "today":
            let today = NSButton(title: "今天", target: self, action: #selector(CalendarToolbar.today))
            today.bezelStyle = .texturedRounded
            today.setAccessibilityLabel(name)
            item.view = today
        case "mode":
            modes.target = self
            modes.action = #selector(selectMode(_:))
            modes.setWidth(40, forSegment: 0)
            modes.setWidth(40, forSegment: 1)
            modes.setAccessibilityLabel(name)
            modes.selectedSegment = 0
            item.view = modes
        default:
            item.target = self
            item.action = #selector(press(_:))
            item.isBordered = true
            if let icon = icons[key] {
                item.image = NSImage(systemSymbolName: icon, accessibilityDescription: name)
            }
        }
        items[key] = item
        return item
    }

    @objc private func today() {
        "today".withCString { send?($0) }
    }
    @objc private func press(_ item: NSToolbarItem) {
        item.itemIdentifier.rawValue.withCString { send?($0) }
    }
    @objc private func selectMode(_ control: NSSegmentedControl) {
        (control.selectedSegment == 0 ? "day" : "week").withCString { send?($0) }
    }
}

@MainActor private struct DesktopCard: View {
    let data: Surface
    let onPress: (String) -> Void
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    private func control(_ name: String, _ icon: String, _ command: String, primary: Bool = false) -> some View {
        Button { onPress(command) } label: {
            Image(systemName: icon).font(.system(size: 13, weight: .semibold))
                .frame(width: 32, height: 32)
                .foregroundStyle(primary ? Color.white : Color.primary)
                .background(primary ? Color(red: 0.14, green: 0.36, blue: 0.85) : Color.primary.opacity(0.09), in: Circle())
                .contentShape(Circle())
        }.buttonStyle(.plain).accessibilityLabel(name).help(name)
    }
    var body: some View {
        let tick: TimeInterval = data.since == nil ? 60 : 1
        let origin = Date(timeIntervalSince1970: floor(Date.now.timeIntervalSince1970 / tick) * tick)
        TimelineView(.periodic(from: origin, by: tick)) { ctx in
            let m = data.moment(ctx.date)
            HStack(spacing: 16) {
                VStack(alignment: .leading, spacing: 4) {
                    Header(moment: m)
                    Text(m.digits).font(.system(size: 36, weight: .medium, design: .rounded))
                        .monospacedDigit().lineLimit(1).minimumScaleFactor(0.76)
                        .contentTransition(reduceMotion ? .identity : .numericText(countsDown: true))
                        .animation(reduceMotion ? nil : .easeOut(duration: 0.16), value: m.seconds)
                    Text(m.task).font(.system(size: 13, weight: .medium)).lineLimit(1)
                        .truncationMode(.tail).help(m.task)
                    Spacer(minLength: 4)
                    HStack(spacing: 10) {
                        if m.phase == "idle" {
                            control("开始", "play.fill", "start", primary: true)
                        } else {
                            control(m.running ? "暂停" : "继续", m.running ? "pause.fill" : "play.fill",
                                    m.running ? "pause" : "resume", primary: true)
                            control("结束专注", "stop.fill", "stop")
                        }
                        Spacer(minLength: 4)
                        control("打开息间", "arrow.up.right", "show")
                    }
                }.frame(width: 136, alignment: .leading)
                if data.size == "medium" {
                    Divider().padding(.vertical, 3)
                    Upcoming(next: m.next)
                }
            }.padding(16).frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .leading)
        }.tint(.blue)
    }
}

@MainActor private final class CardHost: NSHostingView<DesktopCard> {
    override var mouseDownCanMoveWindow: Bool { true }
}

@MainActor private final class Desktop {
    static let shared = Desktop()
    var send: ((String) -> Void)?
    private var panel: NSPanel?
    private var content: NSHostingView<DesktopCard>?
    private var saved: Surface?
    private var previousTap: TimeInterval = -.infinity
    private var frameKey: String { Bundle.main.bundleIdentifier ?? "StillBrief" }

    func render(_ bytes: Data) {
        guard let info = try? JSONDecoder().decode(Surface.self, from: bytes), info != saved else { return }
        let appearance: NSAppearance? = info.theme == "auto" ? nil : NSAppearance(named: info.theme == "dark" ? .darkAqua : .aqua)
        NSApp.appearance = appearance
        if let url = Surface.groupURL {
            do {
                try bytes.write(to: url, options: .atomic)
                WidgetCenter.shared.reloadTimelines(ofKind: "StillBrief.Today")
            } catch { NSLog("StillBrief could not refresh the system widget") }
        }
        let resize = info.size != saved?.size
        saved = info
        if info.size == "off" {
            panel?.orderOut(nil)
            panel = nil
            content = nil
            return
        }
        let card = DesktopCard(data: info) { [weak self] action in
            guard let self else { return }
            let at = ProcessInfo.processInfo.systemUptime
            if action != "show" {
                guard at - self.previousTap >= 0.45 else { return }
                self.previousTap = at
            }
            self.send?(action)
        }
        if !resize, let content { content.rootView = card; return }
        let size = NSSize(width: info.size == "medium" ? 344 : 168, height: 168)
        let screen = panel?.screen ?? NSScreen.main
        guard let visible = screen?.visibleFrame else { return }
        let point = panel?.frame.origin ?? NSPoint(x: visible.maxX - size.width - 20, y: visible.maxY - size.height - 20)
        panel?.orderOut(nil)
        let p = NSPanel(contentRect: NSRect(origin: point, size: size), styleMask: [.borderless, .nonactivatingPanel],
                        backing: .buffered, defer: false)
        p.title = "息间 · 桌面小组件"
        p.isOpaque = false
        p.backgroundColor = .clear
        p.hasShadow = true
        p.isMovableByWindowBackground = true
        p.hidesOnDeactivate = false
        p.isReleasedWhenClosed = false
        p.collectionBehavior = [.canJoinAllSpaces, .stationary, .ignoresCycle]
        p.level = NSWindow.Level(rawValue: Int(CGWindowLevelForKey(.desktopIconWindow)) + 1)
        p.setFrameAutosaveName(frameKey + ".desktop." + info.size)
        var rect = p.frame
        let bounds = (p.screen ?? screen)?.visibleFrame ?? visible
        rect.size = size
        rect.origin.x = min(bounds.maxX - size.width, max(bounds.minX, rect.minX))
        rect.origin.y = min(bounds.maxY - size.height, max(bounds.minY, rect.minY))
        p.setFrame(rect, display: false)
        let host = CardHost(rootView: card)
        host.frame = NSRect(origin: .zero, size: size)
        host.autoresizingMask = [.width, .height]
        if #available(macOS 26.0, *) {
            let glass = NSGlassEffectView(frame: host.frame)
            glass.cornerRadius = 25
            glass.contentView = host
            p.contentView = glass
        } else {
            let material = NSVisualEffectView(frame: host.frame)
            material.state = .active
            material.blendingMode = .behindWindow
            material.material = .hudWindow
            material.wantsLayer = true
            material.layer?.cornerRadius = 24
            material.layer?.masksToBounds = true
            material.addSubview(host)
            p.contentView = material
        }
        p.orderFrontRegardless()
        panel = p
        content = host
    }
}

@_cdecl("sb_tray_time") @MainActor
func updateTrayTime(_ pointer: UnsafeRawPointer, _ value: UnsafePointer<CChar>) {
    let item = Unmanaged<NSStatusItem>.fromOpaque(pointer).takeUnretainedValue()
    guard let button = item.button else { return }
    let time = String(cString: value)
    if time.isEmpty {
        button.title = ""
        item.length = NSStatusItem.variableLength
        return
    }
    if button.title.isEmpty {
        button.font = .monospacedDigitSystemFont(ofSize: NSFont.systemFontSize, weight: .regular)
        button.alignment = .left
        // Reserve the longest supported interval once, including AppKit's icon and margins.
        button.title = "180:00"
        item.length = ceil(button.intrinsicContentSize.width)
    }
    button.title = time.count == 5 ? "\u{2007}" + time : time
}

@_cdecl("sb_install") @MainActor func install(_ pointer: UnsafeMutableRawPointer, _ action: @escaping DispatchAction) {
    CalendarToolbar.shared.attach(to: Unmanaged<NSWindow>.fromOpaque(pointer).takeUnretainedValue(), action: action)
}
@_cdecl("sb_chrome") @MainActor func chrome(_ pointer: UnsafeMutableRawPointer, _ label: UnsafePointer<CChar>,
                                          _ week: Bool, _ mini: Bool, _ locked: Bool) {
    CalendarToolbar.shared.update(Unmanaged<NSWindow>.fromOpaque(pointer).takeUnretainedValue(),
                                  label: String(cString: label), week: week, compact: mini, locked: locked)
}
@_cdecl("sb_card") @MainActor func card(_ ptr: UnsafeRawPointer, _ count: Int) {
    Desktop.shared.render(Data(bytes: ptr, count: count))
}
