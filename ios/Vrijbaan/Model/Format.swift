import Foundation

/// De app is Nederlandstalig, dus getallen altijd met decimale komma ("km 58,3"), ongeacht het toestel.
let dutch = Locale(identifier: "nl_NL")

func nl(_ format: String, _ args: CVarArg...) -> String {
    String(format: format, locale: dutch, arguments: args)
}

/// "350 m" onder de kilometer (per 50 m), anders "2,5 km".
func formatDistance(_ km: Double) -> String {
    km < 1.0 ? nl("%.0f m", Double(Int(km * 1000 / 50)) * 50) : nl("%.1f km", km)
}

/// "+6 min", of nil onder de minuut: een halve minuut is ruis.
func delayText(_ minutes: Double) -> String? {
    let rounded = Int(minutes.rounded())
    return rounded >= 1 ? "+\(rounded) min" : nil
}

/// 4:05, of 1:02:30 boven het uur.
func formatDuration(_ seconds: Double) -> String {
    let total = Int(seconds)
    let h = total / 3600, m = (total % 3600) / 60, s = total % 60
    return h > 0 ? String(format: "%ld:%02ld:%02ld", h, m, s) : String(format: "%ld:%02ld", m, s)
}

func formatBytes(_ bytes: Int64) -> String {
    if bytes >= 1_000_000 { return nl("%.1f MB", Double(bytes) / 1_000_000) }
    if bytes >= 1_000 { return nl("%.0f kB", Double(bytes) / 1_000) }
    return "\(bytes) B"
}

/// "12.345" met punt als duizendtal-scheiding.
func thousands(_ value: Int) -> String {
    let formatter = NumberFormatter()
    formatter.locale = dutch
    formatter.numberStyle = .decimal
    return formatter.string(from: NSNumber(value: value)) ?? "\(value)"
}

/// 10:06, in de tijdzone van het toestel.
func clockTime(_ epochSeconds: Double) -> String {
    let formatter = DateFormatter()
    formatter.locale = dutch
    formatter.dateFormat = "HH:mm"
    return formatter.string(from: Date(timeIntervalSince1970: epochSeconds))
}

/// "21:00" vandaag, "za 21:00" binnen een week, anders "18 jan 12:00".
func dayTime(_ epochSeconds: Double, now: Date = Date(), calendar: Calendar = .current) -> String {
    let moment = Date(timeIntervalSince1970: epochSeconds)
    let days = calendar.dateComponents([.day], from: calendar.startOfDay(for: now), to: calendar.startOfDay(for: moment)).day ?? 0
    let parts = calendar.dateComponents([.hour, .minute, .weekday, .day, .month], from: moment)
    let time = String(format: "%02ld:%02ld", parts.hour ?? 0, parts.minute ?? 0)
    if days == 0 { return time }
    if (-6...6).contains(days) {
        // weekday: 1 = zondag.
        let names = ["zo", "ma", "di", "wo", "do", "vr", "za"]
        return "\(names[((parts.weekday ?? 1) - 1) % 7]) \(time)"
    }
    let months = ["jan", "feb", "mrt", "apr", "mei", "jun", "jul", "aug", "sep", "okt", "nov", "dec"]
    return "\(parts.day ?? 1) \(months[((parts.month ?? 1) - 1) % 12]) \(time)"
}

/// "Rijbaan dicht tot 05:00", "Weg dicht vanaf za 21:00 tot zo 05:00" of alleen "Rijbaan dicht".
func plannedText(label: String, active: Bool, start: Double?, end: Double?, now: Date = Date()) -> String {
    let what = label.capitalizedFirst
    if active, let end { return "\(what) tot \(dayTime(end, now: now))" }
    if !active, let start, let end { return "\(what) \(dayTime(start, now: now))–\(dayTime(end, now: now))" }
    if !active, let start { return "\(what) vanaf \(dayTime(start, now: now))" }
    return what
}

/// "Strook 2", "Stroken 1 en 2", "Stroken 1, 2 en 3".
func laneList(_ lanes: [Int]) -> String {
    switch lanes.count {
    case 0: return "Strook ?"
    case 1: return "Strook \(lanes[0])"
    default: return "Stroken \(lanes.dropLast().map(String.init).joined(separator: ", ")) en \(lanes.last!)"
    }
}

extension String {
    /// Eerste letter een hoofdletter, de rest ongemoeid ("ongeval" → "Ongeval", "A2 dicht" blijft).
    var capitalizedFirst: String {
        guard let first else { return self }
        return first.uppercased() + dropFirst()
    }
}
