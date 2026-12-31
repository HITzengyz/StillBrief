import SwiftUI
import WidgetKit

private struct Entry: TimelineEntry {
    let date: Date
    let moment: Moment?
}

private struct TodayProvider: TimelineProvider {
    private func read() -> Surface? {
        guard let url = Surface.groupURL, let data = try? Data(contentsOf: url),
              let model = try? JSONDecoder().decode(Surface.self, from: data),
              (1...180).contains(model.period) else { return nil }
        return model
    }

    func placeholder(in context: Context) -> Entry {
        let example = Moment(phase: "idle", caption: "当前计划", task: "整理读书笔记",
                             next: Surface.Plan(from: 900, until: 960, title: "组会"),
                             finish: .now, seconds: 2100, fraction: 0)
        return Entry(date: .now, moment: example)
    }

    func getSnapshot(in context: Context, completion: @escaping (Entry) -> Void) {
        let now = Date()
        completion(context.isPreview ? placeholder(in: context) : Entry(date: now, moment: read()?.moment(now)))
    }

    func getTimeline(in context: Context, completion: @escaping (Timeline<Entry>) -> Void) {
        let now = Date()
        guard let model = read() else {
            completion(Timeline(entries: [Entry(date: now, moment: nil)], policy: .never))
            return
        }
        let entries = model.timelineDates(from: now).map { Entry(date: $0, moment: model.moment($0)) }
        let check = min(entries.last?.date ?? now, now.addingTimeInterval(5 * 3600))
        let next = max(check, now.addingTimeInterval(15 * 60))
        completion(Timeline(entries: entries, policy: .after(next)))
    }
}

private struct TodayView: View {
    let entry: Entry
    @Environment(\.widgetFamily) private var family

    var body: some View {
        HStack(spacing: 14) {
            if let m = entry.moment {
                VStack(alignment: .leading, spacing: 5) {
                    Header(moment: m)
                    Group {
                        if m.running {
                            Text(timerInterval: entry.date...m.finish, countsDown: true)
                        } else {
                            Text(m.digits)
                        }
                    }
                    .font(.system(size: 33, weight: .medium, design: .rounded))
                    .monospacedDigit().lineLimit(1).minimumScaleFactor(0.60)
                    Text(m.task).font(.system(size: 13, weight: .medium)).lineLimit(2).privacySensitive()
                }.frame(maxWidth: .infinity, alignment: .leading)
                if family == .systemMedium {
                    Divider().padding(.vertical, 6)
                    Upcoming(next: m.next).privacySensitive()
                }
            } else {
                Label("打开息间，查看今日安排", systemImage: "calendar").font(.callout)
            }
        }
        .containerBackground(.background, for: .widget)
    }
}

@main struct StillBriefToday: Widget {
    var body: some WidgetConfiguration {
        StaticConfiguration(kind: "StillBrief.Today", provider: TodayProvider()) { entry in
            TodayView(entry: entry)
        }
        .configurationDisplayName("今日与专注")
        .description("查看本轮剩余时间、当前任务和下一项日程。")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}
