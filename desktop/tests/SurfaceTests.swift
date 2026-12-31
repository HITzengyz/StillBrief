import AppKit
import Foundation

@main struct SurfaceTests {
    static var commands: [String] = []

    @MainActor static func main() throws {
        let start: Int64 = 1_800_000_000_000
        let day = Date(timeIntervalSince1970: Double(start) / 1000)
        let now = day.addingTimeInterval(600)
        let plans = [Surface.Plan(from: 10, until: 25, title: "阅读"), .init(from: 30, until: 60, title: "讨论")]
        let model = Surface(start: start, plans: plans, period: 35, since: nil, spent: 0,
                            title: nil, theme: "auto", size: "off")
        let before = model.moment(now.addingTimeInterval(-1))
        precondition(before.caption == "待开始" && before.next?.title == "阅读")
        let at = model.moment(now)
        precondition(at.task == "阅读" && at.next?.clock == "00:30" && at.digits == "35:00")
        precondition(model.moment(day.addingTimeInterval(25 * 60)).task == "自由专注")
        precondition(model.moment(now.addingTimeInterval(86400)).next == nil)
        precondition(model.timelineDates(from: day) == [0, 10, 25, 30, 60].map { day.addingTimeInterval($0 * 60) })
        let running = Surface(start: start, plans: plans, period: 35, since: start, spent: 0,
                              title: "写作", theme: "dark", size: "medium")
        let atEnd = day.addingTimeInterval(2100)
        precondition(running.moment(now).task == "写作" && running.moment(now).seconds == 1500)
        precondition(running.moment(atEnd.addingTimeInterval(-0.001)).digits == "00:01")
        precondition(running.moment(atEnd).digits == "35:00" && running.moment(atEnd).caption == "第 2 轮")
        precondition(running.timelineDates(from: now).contains(atEnd))
        precondition(running.moment(now.addingTimeInterval(4200)).digits == "25:00")
        let paused = Surface(start: start, plans: plans, period: 180, since: nil, spent: 600000,
                             title: "写作", theme: "light", size: "small")
        precondition(paused.moment(day).digits == "170:00" && paused.moment(atEnd).digits == "170:00")
        precondition(paused.moment(atEnd).phase == "paused")
        let decoded = try JSONDecoder().decode(Surface.self, from: JSONEncoder().encode(paused))
        precondition(decoded == paused)

        // Build real AppKit controls in two hidden windows, including a close/reopen cycle.
        _ = NSApplication.shared
        for _ in 0..<2 {
            let w = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 1000, height: 680),
                             styleMask: [.titled, .resizable, .closable, .miniaturizable], backing: .buffered, defer: false)
            w.isReleasedWhenClosed = false
            let bar = CalendarToolbar.shared
            bar.attach(to: w, action: { SurfaceTests.commands.append(String(cString: $0)) })
            let items = w.toolbar!.items
            for type in [NSWindow.ButtonType.closeButton, .miniaturizeButton, .zoomButton] {
                precondition(w.standardWindowButton(type) != nil)
            }
            let today = items.first { $0.itemIdentifier.rawValue == "today" }!.view as! NSButton
            let mode = items.first { $0.itemIdentifier.rawValue == "mode" }!.view as! NSSegmentedControl
            let date = items.first { $0.itemIdentifier.rawValue == "date" }!.view as! NSTextField
            bar.update(w, label: "12月31日", week: true, compact: false, locked: true)
            precondition(today.title == "今天" && today.intrinsicContentSize.width > 20)
            precondition(!today.isEnabled && !mode.isEnabled && mode.selectedSegment == 1)
            precondition(date.stringValue == "12月31日")
            bar.update(w, label: "1月1日", week: false, compact: true, locked: false)
            precondition(!w.toolbar!.isVisible)
            bar.update(w, label: "1月1日", week: false, compact: false, locked: false)
            precondition(w.toolbar!.isVisible && mode.isEnabled && mode.selectedSegment == 0)
            today.performClick(nil)
            w.close()
        }
        precondition(commands == ["today", "today"])
        print("Surface, timeline boundaries and AppKit toolbar: ok")
    }
}
