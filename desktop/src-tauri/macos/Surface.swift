import Foundation
import SwiftUI

// The panel and WidgetKit extension share this small, display-only model.
// Day boundaries follow the calendar's UTC+8 convention, not the computer's time zone.
struct Surface: Codable, Equatable {
    struct Plan: Codable, Equatable {
        let from, until: Int
        let title: String
        var clock: String { String(format: "%02d:%02d", from / 60, from % 60) }
    }
    let start: Int64
    let plans: [Plan]
    let period: Int
    let since: Int64?
    let spent: Int64
    var leftAtStart: Int64? = nil
    var expires: Int64? = nil
    let title: String?
    let theme, size: String

    static var groupURL: URL? {
        guard let group = Bundle.main.object(forInfoDictionaryKey: "StillBriefGroup") as? String else { return nil }
        return FileManager.default.containerURL(forSecurityApplicationGroupIdentifier: group)?
            .appendingPathComponent("today.json")
    }

    // Schedule real boundaries in advance. The widget host draws the seconds itself.
    func timelineDates(from date: Date) -> [Date] {
        let midnight = Date(timeIntervalSince1970: Double(start) / 1000)
        let horizon = date.addingTimeInterval(6 * 3600)
        var points: Set<Date> = [date]
        for plan in plans {
            for boundary in [plan.from, plan.until] {
                let change = midnight.addingTimeInterval(Double(boundary) * 60)
                if change > date && change <= horizon { points.insert(change) }
            }
        }
        if since != nil {
            var next = moment(date).finish
            for _ in 0..<48 where next <= horizon {
                points.insert(next)
                next.addTimeInterval(Double(period) * 60)
            }
        }
        return Array(points.sorted().prefix(48))
    }

    func moment(_ date: Date) -> Moment {
        let now = Int64((date.timeIntervalSince1970 * 1000).rounded())
        let minute = (now - start) / 60_000
        let today = now >= start && minute < 1440
        let current = today ? plans.first { $0.from <= minute && minute < $0.until } : nil
        let following = today ? plans.first { $0.from > minute } : nil
        let duration = Int64(period) * 60_000
        let elapsed = spent + (since.map { max(0, now - $0) } ?? 0)
        let delta = since.map { max(0, now - $0) } ?? 0
        let first = leftAtStart ?? (duration - spent % duration)
        let raw = delta < first ? first - delta : duration - (delta - first) % duration
        let left = max(0, min(raw, expires.map { $0 - now } ?? raw))
        let phase = title == nil ? "idle" : since == nil ? "paused" : "running"
        let caption = phase == "idle" ? (current == nil ? "待开始" : "当前计划")
            : phase == "paused" ? "已暂停" : "第 \(elapsed / duration + 1) 轮"
        return Moment(phase: phase, caption: caption, task: title ?? current?.title ?? "自由专注",
                      next: following, finish: date.addingTimeInterval(Double(left) / 1000),
                      seconds: Int((left + 999) / 1000), fraction: Double(max(0, duration - left)) / Double(duration))
    }
}

struct Moment {
    let phase, caption, task: String
    let next: Surface.Plan?
    let finish: Date
    let seconds: Int
    let fraction: Double
    var running: Bool { phase == "running" }
    var digits: String { String(format: "%02d:%02d", seconds / 60, seconds % 60) }
}

struct Header: View {
    let moment: Moment
    var body: some View {
        HStack(spacing: 7) {
            ZStack {
                Circle().stroke(Color.secondary.opacity(0.22), lineWidth: 3)
                Circle().trim(from: 0, to: moment.phase == "idle" ? 1 : max(0.025, moment.fraction))
                    .stroke(Color.accentColor, style: StrokeStyle(lineWidth: 3, lineCap: .round))
                    .rotationEffect(.degrees(-90))
                if moment.phase == "idle" { Circle().fill(Color.accentColor).padding(6) }
            }.frame(width: 16, height: 16).accessibilityHidden(true)
            Text(moment.caption).font(.system(size: 12, weight: .medium)).foregroundStyle(.secondary)
        }.lineLimit(1)
    }
}

struct Upcoming: View {
    let next: Surface.Plan?
    var body: some View {
        VStack(alignment: .leading, spacing: 5) {
            Label("下一项", systemImage: "calendar").font(.system(size: 12, weight: .medium)).foregroundStyle(.secondary)
            if let plan = next {
                Text(plan.clock).font(.system(size: 22, weight: .medium, design: .rounded)).monospacedDigit()
                Text(plan.title).font(.system(size: 13, weight: .medium)).lineLimit(2)
            } else {
                Text("今天没有后续安排").font(.system(size: 13)).foregroundStyle(.secondary).lineLimit(2)
            }
        }.frame(maxWidth: .infinity, alignment: .leading)
    }
}
