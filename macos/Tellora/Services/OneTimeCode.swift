import Foundation

/// Finds a one-time code (OTP) in a phone notification, for "Copy Code".
///
/// A code is 4 to 8 digits, or 3 + 3 digits split by a space or a hyphen
/// ("123 456", "123-456"), possibly after a prefix such as "G-" (Google),
/// which isn't copied. The notification must mention a code: "OTP", "code",
/// "PIN", "password", "verification"… (or ओटीपी, कोड).
///
/// Numbers that are clearly something else are skipped: amounts (after Rs,
/// INR, ₹, $…), card and account numbers ("ending 1234", "XX1234"), times,
/// dates, phone numbers and parts of longer numbers. Of the rest, one right
/// next to the word wins ("OTP is 482913", "482913 is your code"); otherwise
/// the one closest to it. A year ("2025") only counts right next to the word.
nonisolated enum OneTimeCode {

    /// The code in a notification's `body`, or nil. `title` only counts for
    /// the "mentions a code" check (an app may title it "Verification code").
    static func find(title: String, body: String) -> String? {
        let text = body as NSString
        let keywords = ranges(of: keyword, in: body)
        if keywords.isEmpty && ranges(of: keyword, in: title).isEmpty { return nil }

        let found = candidates(in: text)
        if let strong = found.first(where: { isNextToWord($0, in: text) }) { return strong.code }

        let plausible = found.filter { !$0.isYearLike }
        if keywords.isEmpty {
            // Only the title mentions a code: the body's number, if it has just one.
            return plausible.count == 1 ? plausible[0].code : nil
        }
        let near = plausible
            .map { candidate in (candidate, keywords.map { distance(candidate.range, $0) }.min() ?? .max) }
            .filter { $0.1 <= maxDistance }
        // Nearest first; on a tie, a 6-digit code, then the earlier one.
        return near.min { a, b in
            if a.1 != b.1 { return a.1 < b.1 }
            return (a.0.code.count == 6 ? 0 : 1) < (b.0.code.count == 6 ? 0 : 1)
        }?.0.code
    }

    // MARK: - Candidates

    private struct Candidate {
        /// Digits only.
        let code: String
        /// In the body, including a prefix such as "G-".
        let range: NSRange
        let isYearLike: Bool
    }

    /// Characters between a code-word and a weak candidate, at most.
    private static let maxDistance = 80

    /// Digits, possibly in groups split by single spaces or hyphens: ASCII
    /// digits only, so the copied code types into any website.
    private static let run = try! NSRegularExpression(pattern: "[0-9]+(?:[ \\-][0-9]+)*")

    private static let keyword = try! NSRegularExpression(
        pattern: "(?<![\\p{L}\\p{M}\\p{N}])(?:otp|passcode|password|[mt]?pin|codes?|verification|verify|2fa|ओटीपी|कोड)(?![\\p{L}\\p{M}\\p{N}])",
        options: [.caseInsensitive])

    /// "OTP is ", "code: ", "PIN - " right before the number.
    private static let wordBefore = try! NSRegularExpression(
        pattern: "(?<![\\p{L}\\p{M}\\p{N}])(?:otp|passcode|password|[mt]?pin|code|ओटीपी|कोड)\\s*(?:is\\s*)?[:=\\-]?\\s*$",
        options: [.caseInsensitive])

    /// " is your Amazon OTP", " as your verification code", " - OTP" right after the number.
    private static let wordAfter = try! NSRegularExpression(
        pattern: "^(?:\\s*(?:is|as)\\s+(?:[\\p{L}\\p{M}'\\-]+\\s+){0,5}|\\s*[:\\-]\\s*)(?:otp|passcode|password|[mt]?pin|code|ओटीपी|कोड)(?![\\p{L}\\p{M}\\p{N}])",
        options: [.caseInsensitive])

    /// The word right before means the number is money, an account, a card, an order…
    private static let notCodeBefore: Set<String> = [
        "rs", "inr", "usd", "eur", "gbp", "aed", "₹", "$", "€", "£", "¥", "amt", "amount", "rupees",
        "bal", "balance", "ending", "card", "a/c", "ac", "acct", "account", "no", "ref", "order", "txn",
        "id", "call", "phone", "mobile", "tel", "dial", "flat", "room",
    ]
    /// The word right after means the number is a time, an amount, a size…
    private static let notCodeAfter: Set<String> = [
        "hrs", "hr", "hours", "hour", "mins", "min", "minutes", "minute", "secs", "sec", "seconds",
        "am", "pm", "days", "day", "rs", "inr", "km", "kg", "gb", "mb", "kb", "points", "pts",
    ]
    private static let months: Set<String> = [
        "jan", "january", "feb", "february", "mar", "march", "apr", "april", "may", "jun", "june",
        "jul", "july", "aug", "august", "sep", "sept", "september", "oct", "october", "nov",
        "november", "dec", "december",
    ]
    /// Words that can sit before a hyphen in front of the code ("OTP-4829").
    private static let codeWords: Set<String> = ["otp", "code", "pin", "mpin", "tpin", "passcode"]

    private static func candidates(in text: NSString) -> [Candidate] {
        var found: [Candidate] = []
        for match in run.matches(in: text as String, range: NSRange(location: 0, length: text.length)) {
            let groups = text.substring(with: match.range).split { $0 == " " || $0 == "-" }.map(String.init)
            let code: String
            if groups.count == 1, (4...8).contains(groups[0].count) {
                code = groups[0]
            } else if groups.count == 2, groups.allSatisfy({ $0.count == 3 }) {
                code = groups.joined()
            } else {
                continue   // too short or long, or a phone number, date or longer number
            }
            guard let start = start(of: match.range, in: text), endIsClear(match.range, in: text) else { continue }

            let before = words(before: start, in: text, count: 2)
            if let previous = before.first, notCodeBefore.contains(previous) { continue }
            if before.count == 2, before[1] == "ending" { continue }   // "ending in 1234"
            if let next = word(after: NSMaxRange(match.range), in: text), notCodeAfter.contains(next) { continue }

            let yearLike = code.count == 4 && (1900...2099).contains(Int(code) ?? 0)
            if yearLike && before.contains(where: months.contains) { continue }   // "12 May 2025"
            found.append(Candidate(code: code,
                                   range: NSRange(location: start, length: NSMaxRange(match.range) - start),
                                   isYearLike: yearLike))
        }
        return found
    }

    /// Where the code starts, including a prefix such as "G-", or nil if
    /// what comes right before rules it out.
    private static func start(of range: NSRange, in text: NSString) -> Int? {
        let start = range.location
        guard start > 0 else { return start }
        let previous = character(at: start - 1, in: text)
        if previous.isLetter || previous.isNumber || "#*+₹$€£¥@&%.,/_\\".contains(previous) { return nil }
        switch previous {
        case ":", "=":
            // "OTP:482913", but not the minutes of "10:30".
            return start >= 2 && character(at: start - 2, in: text).isNumber ? nil : start
        case "-":
            // "G-482913", "FB-12345", "OTP-4829"; not "May-2025".
            let word = letters(endingAt: start - 1, in: text)
            if word.isEmpty { return start }
            if word.count <= 2 && word == word.uppercased() { return start - 1 - word.utf16.count }
            return codeWords.contains(word.lowercased()) ? start : nil
        default:
            return start
        }
    }

    /// False if the number goes on: "2000.00", "10:30", "4829abc", "50%".
    private static func endIsClear(_ range: NSRange, in text: NSString) -> Bool {
        let end = NSMaxRange(range)
        guard end < text.length else { return true }
        let next = character(at: end, in: text)
        if next.isLetter || next.isNumber || "%₹$".contains(next) { return false }
        if ".,:/-".contains(next), end + 1 < text.length, character(at: end + 1, in: text).isNumber { return false }
        return true
    }

    private static func isNextToWord(_ candidate: Candidate, in text: NSString) -> Bool {
        let beforeStart = max(0, candidate.range.location - 40)
        let before = text.substring(with: NSRange(location: beforeStart, length: candidate.range.location - beforeStart))
        if wordBefore.firstMatch(in: before, range: NSRange(location: 0, length: (before as NSString).length)) != nil {
            return true
        }
        let end = NSMaxRange(candidate.range)
        let after = text.substring(with: NSRange(location: end, length: min(60, text.length - end)))
        return wordAfter.firstMatch(in: after, range: NSRange(location: 0, length: (after as NSString).length)) != nil
    }

    // MARK: - Text helpers

    private static func ranges(of pattern: NSRegularExpression, in string: String) -> [NSRange] {
        pattern.matches(in: string, range: NSRange(location: 0, length: (string as NSString).length)).map(\.range)
    }

    /// Characters between two ranges (0 if they touch or overlap).
    private static func distance(_ a: NSRange, _ b: NSRange) -> Int {
        if NSMaxRange(a) <= b.location { return b.location - NSMaxRange(a) }
        if NSMaxRange(b) <= a.location { return a.location - NSMaxRange(b) }
        return 0
    }

    private static func character(at index: Int, in text: NSString) -> Character {
        Unicode.Scalar(text.character(at: index)).map(Character.init) ?? " "
    }

    /// The letters right before `end` ("G" in "G-").
    private static func letters(endingAt end: Int, in text: NSString) -> String {
        var start = end
        while start > 0, character(at: start - 1, in: text).isLetter { start -= 1 }
        return text.substring(with: NSRange(location: start, length: end - start))
    }

    /// Up to `count` words before `index`, nearest first, lowercased. A
    /// currency sign counts as a word; "a/c" is one word.
    private static func words(before index: Int, in text: NSString, count: Int) -> [String] {
        var words: [String] = []
        var i = index
        while words.count < count {
            while i > 0, isSkippable(character(at: i - 1, in: text)) { i -= 1 }
            guard i > 0 else { break }
            let last = character(at: i - 1, in: text)
            if "₹$€£¥".contains(last) {
                words.append(String(last))
                i -= 1
                continue
            }
            let end = i
            while i > 0, isWordCharacter(character(at: i - 1, in: text)) { i -= 1 }
            guard i < end else { break }
            words.append(text.substring(with: NSRange(location: i, length: end - i)).lowercased())
        }
        return words
    }

    /// The word right after `index`, lowercased.
    private static func word(after index: Int, in text: NSString) -> String? {
        var i = index
        while i < text.length, character(at: i, in: text) == " " { i += 1 }
        let start = i
        while i < text.length, character(at: i, in: text).isLetter { i += 1 }
        return i > start ? text.substring(with: NSRange(location: start, length: i - start)).lowercased() : nil
    }

    private static func isWordCharacter(_ c: Character) -> Bool { c.isLetter || c.isNumber || c == "/" }

    private static func isSkippable(_ c: Character) -> Bool {
        !isWordCharacter(c) && !"₹$€£¥".contains(c)
    }
}
