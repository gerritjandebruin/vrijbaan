import SwiftUI
import XCTest
@testable import Vrijbaan

/// Dezelfde gevallen als de Android-tests, met de echte serverantwoorden uit app/src/test/resources.
final class ParsingTests: XCTestCase {
    private func fixture(_ name: String) throws -> Data {
        let url = try XCTUnwrap(Bundle(for: Self.self).url(forResource: name, withExtension: "json"), "fixture \(name) ontbreekt")
        return try Data(contentsOf: url)
    }

    func testOnRoad() throws {
        let response = try JSONDecoder().decode(AheadResponse.self, from: fixture("ahead_on_road"))
        let ahead = try XCTUnwrap(response.roadAhead())
        XCTAssertEqual(ahead.position.road, "A10")
        XCTAssertEqual(ahead.position.carriageway, .right)
        XCTAssertEqual(response.tracker?.road, "A10")
        let stretches = ahead.items.compactMap { if case .slow(let s) = $0 { return s } else { return nil } }
        let gantries = ahead.items.compactMap { if case .gantry(let g) = $0 { return g } else { return nil } }
        XCTAssertFalse(stretches.isEmpty)
        XCTAssertTrue(gantries.contains { $0.hasClosure })
        let jam = try XCTUnwrap(stretches.first { $0.level == .jam })
        XCTAssertEqual(jam.causeLabel, "ongeval")
        XCTAssertEqual(jam.delayMinutes, 13.4, accuracy: 0.001)
        XCTAssertEqual(ahead.incidents.map(\.label), ["pechgeval"])
        XCTAssertEqual(ahead.bridges.map(\.distanceKm), [6.4])
        XCTAssertEqual(ahead.planned.map(\.label), ["rijbaan dicht"])
        XCTAssertEqual(ahead.delayMinutes, 15.2, accuracy: 0.001)
        XCTAssertEqual(ahead.legalSpeedKmh, 100)
        XCTAssertEqual(ahead.legalSpeedNote, "6-19 u 100, anders 130")
        XCTAssertEqual(ahead.laneSpeedsHere.map(\.lane), [1, 2, 3])
        let distances = ahead.timeline.map(\.distanceKm)
        XCTAssertEqual(distances, distances.sorted())
        XCTAssertEqual(ahead.timeline.count, ahead.items.count + ahead.incidents.count + ahead.bridges.count + ahead.planned.count)
    }

    func testOffRoad() throws {
        let json = #"{"updated_at":1795975397.9,"status":"off_road","tracker":null}"#
        let response = try JSONDecoder().decode(AheadResponse.self, from: Data(json.utf8))
        XCTAssertNil(response.roadAhead())
        XCTAssertEqual(response.status, "off_road")
    }

    func testUnknownValuesDoNotBreakOlderApp() throws {
        let json = #"""
        {"status":"on_road","position":{"road":"A2","carriageway":"R","km":40.1},"direction_known":true,
         "items":[{"type":"nieuw","distance_km":1,"until_distance_km":1,"km":41},
                  {"type":"gantry","distance_km":2,"until_distance_km":2,"km":42,"lanes":[{"lane":1,"aspect":"iets_nieuws"}]}]}
        """#
        let ahead = try XCTUnwrap(try JSONDecoder().decode(AheadResponse.self, from: Data(json.utf8)).roadAhead())
        XCTAssertEqual(ahead.items.count, 1)
        guard case .gantry(let gantry) = ahead.items[0] else { return XCTFail("geen portaal") }
        XCTAssertEqual(gantry.lanes.first?.aspect, .unknown)
    }

    func testOverview() throws {
        let overview = try JSONDecoder().decode(Overview.self, from: fixture("overview"))
        XCTAssertFalse(overview.jams.isEmpty || overview.closures.isEmpty)
        let health = try JSONDecoder().decode(Health.self, from: fixture("health"))
        XCTAssertTrue(health.ready)
    }

    func testFeedbackBodyIsForIos() throws {
        let body = try FeedbackRequest(text: "test", category: "sign", version: "0.2.0 (1)", lat: 52.1, lon: 5.1).json()
        let object = try XCTUnwrap(try JSONSerialization.jsonObject(with: body) as? [String: Any])
        XCTAssertEqual(object["client"] as? String, "ios")
        XCTAssertEqual(object["category"] as? String, "sign")
        XCTAssertNil(object["bearing"])
    }
}

final class LogicTests: XCTestCase {
    private func pts(_ p: [(Double, Double)]) -> [SpeedPoint] { p.map { SpeedPoint(km: $0.0, kmh: $0.1) } }

    func testEachPointColoursTheRoadUntilTheNextAndEqualColoursMerge() {
        let blocks = speedBlocks(pts([(-0.3, 100), (0.5, 98), (1.0, 30), (1.5, 10), (2.0, 90)]), lookaheadKm: 3)
        XCTAssertEqual(blocks.map(\.band), [.free, .jam, .free])
        XCTAssertEqual(blocks[0].fromKm, 0, accuracy: 1e-9)
        XCTAssertEqual(blocks[1].fromKm, 1, accuracy: 1e-9)
        XCTAssertEqual(blocks[1].toKm, 2, accuracy: 1e-9)
        XCTAssertEqual(blocks[1].speedKmh!, 10, accuracy: 1e-9)
        XCTAssertEqual(blocks[0].speedKmh!, 99, accuracy: 1e-9)
        XCTAssertEqual(blocks.last!.toKm, 3, accuracy: 1e-9)
    }

    func testALongGapWithoutPointsIsGrey() {
        let blocks = speedBlocks(pts([(0, 100), (0.5, 100), (3, 100)]), lookaheadKm: 4)
        XCTAssertEqual(blocks.map(\.band), [.free, .noData, .free])
        XCTAssertEqual(blocks[1].fromKm, 1, accuracy: 1e-9)
        XCTAssertEqual(blocks[1].toKm, 3, accuracy: 1e-9)
        XCTAssertNil(blocks[1].speedKmh)
    }

    func testLaneAdvice() {
        let exit = LaneAdvice.of([LaneSpeed(lane: 1, averageSpeedKmh: 95), LaneSpeed(lane: 2, averageSpeedKmh: 80), LaneSpeed(lane: 3, averageSpeedKmh: 12)])
        XCTAssertEqual(exit, LaneAdvice(right: true, count: 1))
        XCTAssertEqual(exit?.spoken, "De rechterstrook staat vast, links rijdt door.")
        XCTAssertNil(LaneAdvice.of([LaneSpeed(lane: 1, averageSpeedKmh: 10), LaneSpeed(lane: 2, averageSpeedKmh: 12)]))
    }

    func testFineThresholdFollowsTheOmExamples() {
        XCTAssertEqual(fineThresholdKmh(80), 87)
        XCTAssertEqual(fineThresholdKmh(100), 108)
        XCTAssertEqual(fineThresholdKmh(120), 128)
        XCTAssertEqual(fineThresholdKmh(130), 139)
    }

    func testSectionTrackerFromTheStart() throws {
        var now = 0.0
        let tracker = SectionTracker { now }
        func at(_ seconds: Double, _ remaining: Double) -> SectionProgress? {
            now = seconds
            return tracker.update([SectionControl(
                name: "Trajectcontrole A2 rechts", distanceKm: 0, untilDistanceKm: remaining + 4, lengthKm: 10, isHere: true,
                maxSpeedKmh: 100, osmId: 1, sectionOsmId: 1, sectionUntilKm: remaining, sectionLengthKm: 6
            )])
        }
        let start = try XCTUnwrap(at(0, 5.9))
        XCTAssertTrue(start.fromStart)
        XCTAssertNil(start.averageKmh)
        let p = try XCTUnwrap(at(60, 3.9))
        XCTAssertEqual(p.averageKmh!, 126, accuracy: 0.5)
        XCTAssertTrue(p.isTooFast)
        XCTAssertEqual(p.minRemainingSeconds!, 156, accuracy: 0.5)
        XCTAssertEqual(p.allowedKmh!, 90, accuracy: 0.5)
        XCTAssertEqual(p.distanceFraction, 0.35, accuracy: 0.001)
    }

    func testAlertsOncePerJam() throws {
        let response = try JSONDecoder().decode(AheadResponse.self, from: Data(contentsOf: XCTUnwrap(
            Bundle(for: Self.self).url(forResource: "ahead_on_road", withExtension: "json"))))
        var ahead = try XCTUnwrap(response.roadAhead())
        ahead.directionKnown = true
        let alerts = AheadAlerts(radiusKm: 100, wrongWayRadiusKm: 100)
        var seen = Set<String>()
        while let alert = alerts.check(ahead) {
            XCTAssertFalse(seen.contains(alert.id), "dubbel: \(alert.id)")
            XCTAssertFalse(alert.spoken.isEmpty)
            seen.insert(alert.id)
        }
        XCTAssertFalse(seen.isEmpty)
    }

    func testDayTime() {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = TimeZone(identifier: "Europe/Amsterdam")!
        let now = Date(timeIntervalSince1970: 1_797_000_000) // vr 11 dec 2026 15:40
        XCTAssertEqual(dayTime(1_797_000_000 + 3600, now: now, calendar: calendar).count, 5)
        XCTAssertEqual(dayTime(1_797_000_000 + 86_400, now: now, calendar: calendar), "za 15:40")
        XCTAssertEqual(laneList([1, 2, 3]), "Stroken 1, 2 en 3")
        XCTAssertEqual(formatDistance(0.37), "350 m")
        XCTAssertEqual(formatDistance(2.46), "2,5 km")
        XCTAssertEqual(formatDuration(3750), "1:02:30")
    }
}

/**
 * Afbeeldingen van het rijscherm met het echte A10-antwoord, licht en donker, om de opmaak te bekijken
 * zonder iPhone. Alleen als TEST_RUNNER_SNAPSHOT_DIR gezet is (de workflow doet dat en bewaart ze).
 */
@MainActor
final class SnapshotTests: XCTestCase {
    func testDrivingScreen() throws {
        guard let dir = ProcessInfo.processInfo.environment["SNAPSHOT_DIR"] else { throw XCTSkip("geen SNAPSHOT_DIR") }
        let data = try Data(contentsOf: XCTUnwrap(Bundle(for: Self.self).url(forResource: "ahead_on_road", withExtension: "json")))
        let ahead = try XCTUnwrap(try JSONDecoder().decode(AheadResponse.self, from: data).roadAhead())
        let now = Date().timeIntervalSince1970
        let progress = SectionProgress(
            sectionId: 1, name: "A2", limitKmh: 100, sectionLengthKm: 6, sectionRemainingKm: 3.9, trajectRemainingKm: 7.9,
            measuredKm: 2.1, measuredSeconds: 70, fromStart: true, averageKmh: 108, allowedKmh: 95,
            minRemainingSeconds: 150, computedAt: now, minTotalSeconds: 216
        )
        var withSection = ahead
        withSection.sectionControls = [SectionControl(name: "A2", distanceKm: 0, untilDistanceKm: 7.9, lengthKm: 10, isHere: true,
                                                      maxSpeedKmh: 100, osmId: 1, sectionUntilKm: 3.9, sectionLengthKm: 6)]
        let engine = DrivingEngine()
        for (name, scheme) in [("licht", ColorScheme.light), ("donker", ColorScheme.dark)] {
            try render(RoadAheadList(ahead: ahead), engine: engine, scheme: scheme, to: "\(dir)/onderweg-\(name).png")
            try render(RoadAheadList(ahead: withSection, progress: progress), engine: engine, scheme: scheme,
                       to: "\(dir)/trajectcontrole-\(name).png")
        }
    }

    private func render(_ view: some View, engine: DrivingEngine, scheme: ColorScheme, to path: String) throws {
        let content = view
            .environmentObject(engine)
            .frame(width: 393)
            .background(Palette.background)
            .environment(\.colorScheme, scheme)
        let renderer = ImageRenderer(content: content)
        renderer.scale = 2
        let image = try XCTUnwrap(renderer.uiImage)
        try XCTUnwrap(image.pngData()).write(to: URL(fileURLWithPath: path))
    }
}
