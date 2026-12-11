import io
from pathlib import Path

from pytest import approx

from vrijbaan.model import (
    Carriageway,
    MeasurementLocation,
    SignalAspect,
    SignalLocation,
    SpeedMeasurement,
    detect_closures,
)
from vrijbaan.ndw import (
    ConditionalCache,
    FeedResult,
    parse_location_table,
    parse_matrix_signals,
    parse_speed_measurements,
)
from vrijbaan.ndw.client import MATRIX_SIGNALS, NOT_MODIFIED, SITUATIONS, TRAFFIC_SPEED

FIXTURES = Path(__file__).parent / "fixtures"
R, L, U = Carriageway.RIGHT, Carriageway.LEFT, Carriageway.UNKNOWN


def fixture(name):
    return (FIXTURES / name).open("rb")


def xml(text):
    return io.BytesIO(text.encode())


# -- matrixborden, DATEX II-vorm --


def test_parseert_alle_vms_units_uit_de_feed():
    with fixture("msi-sample.xml") as fh:
        signals = parse_matrix_signals(fh)
    assert [s.unit_id for s in signals] == [
        "A2 R 57.435 lane 1",
        "A2 R 57.435 lane 2",
        "A2 R 57.435 lane 3",
        "A13 L 12.100 lane 1",
        "N201 R 5.200 lane 1",
    ]


def test_herkent_rood_kruis_invoegpijl_en_snelheidsbeperking():
    with fixture("msi-sample.xml") as fh:
        by_id = {s.unit_id: s for s in parse_matrix_signals(fh)}
    assert by_id["A2 R 57.435 lane 1"].aspect == SignalAspect.RED_CROSS
    assert by_id["A2 R 57.435 lane 2"].aspect == SignalAspect.MERGE_LEFT
    assert by_id["A2 R 57.435 lane 3"].aspect == SignalAspect.SPEED_LIMIT
    assert by_id["A2 R 57.435 lane 3"].speed_limit_kmh == 50
    assert by_id["A13 L 12.100 lane 1"].aspect == SignalAspect.BLANK


def test_neemt_publicatietijd_en_ruwe_omschrijvingen_mee():
    with fixture("msi-sample.xml") as fh:
        signal = parse_matrix_signals(fh)[0]
    assert signal.publication_time == "2026-08-28T07:00:00Z"
    assert signal.raw_descriptions == ("lane_closed",)


# -- matrixborden, het echte NdwVms-formaat --


def ndwvms():
    with fixture("msi-ndwvms-sample.xml") as fh:
        return parse_matrix_signals(fh)


def test_parseert_events_met_display_en_dedupliceert_per_sign_id():
    # 6 events, waarvan 1 zonder display en 2 voor hetzelfde bord: 4 borden.
    assert len(ndwvms()) == 4


def test_laatste_event_per_bord_wint():
    signal = next(s for s in ndwvms() if s.unit_id == "RWS-A2-R-57.435-L1")
    assert signal.aspect == SignalAspect.CLOSED_AHEAD
    assert signal.publication_time == "2026-08-28T10:39:01.8Z"


def test_neemt_de_locatie_direct_uit_de_feed_over():
    signal = next(s for s in ndwvms() if s.unit_id == "RWS-A2-R-57.435-L2")
    assert signal.aspect == SignalAspect.MERGE_LEFT
    assert signal.location == SignalLocation(road="A2", kilometer=57.435, lane=2, carriageway=R)


def test_leest_de_snelheid_van_een_speedlimit_display():
    signal = next(s for s in ndwvms() if s.unit_id == "RWS-A2-R-57.435-L3")
    assert signal.aspect == SignalAspect.SPEED_LIMIT
    assert signal.speed_limit_kmh == 50


def test_blanco_bord_en_linkerrijbaan_worden_herkend():
    signal = next(s for s in ndwvms() if s.unit_id == "RWS-A13-L-12.100-L1")
    assert signal.aspect == SignalAspect.BLANK
    assert signal.location.carriageway == L


def test_afsluitingsdetectie_gebruikt_de_feedlocatie():
    closures = detect_closures(ndwvms(), road_filter="A2")
    assert [c.location.lane for c in closures] == [1, 2]
    assert closures[0].location.carriageway == R


# Zo staat het in de live feed (2026-10): per bord een oud locatie-event en een vers display-event.
SPLIT_EVENTS = """
<NdwVms><variable_message_sign_events>
  <event><ts_event>2025-03-26T10:27:15.999Z</ts_event><ts_state>2025-03-26T10:27:15.999Z</ts_state>
    <sign_id><uuid>bord-1</uuid></sign_id>
    <lanelocation><road>A2</road><carriageway>R</carriageway><lane>1</lane><km>134.96</km></lanelocation></event>
  <event><ts_event>2025-03-26T10:27:16Z</ts_event><ts_state>2025-03-26T10:27:16Z</ts_state>
    <sign_id><uuid>bord-2</uuid></sign_id>
    <lanelocation><road>A2</road><carriageway>m</carriageway><lane>1</lane><km>135.2</km></lanelocation></event>
  <event><ts_event>2026-10-01T01:05:11.617Z</ts_event><ts_state>2026-10-01T01:05:09.000Z</ts_state>
    <sign_id><uuid>bord-1</uuid></sign_id><display><lane_closed/></display></event>
  <event><ts_event>2026-10-01T01:05:12Z</ts_event><ts_state>2026-10-01T01:05:12Z</ts_state>
    <sign_id><uuid>bord-2</uuid></sign_id><display><speedlimit>70</speedlimit></display></event>
</variable_message_sign_events></NdwVms>
"""


def test_voegt_los_locatie_event_en_display_event_van_hetzelfde_bord_samen():
    signal = next(s for s in parse_matrix_signals(xml(SPLIT_EVENTS)) if s.unit_id == "bord-1")
    assert signal.aspect == SignalAspect.RED_CROSS
    assert signal.location == SignalLocation(road="A2", kilometer=134.96, lane=1, carriageway=R)


def test_kleine_letter_als_rijbaan_is_een_verbindingsweg_niet_rechts():
    signal = next(s for s in parse_matrix_signals(xml(SPLIT_EVENTS)) if s.unit_id == "bord-2")
    assert signal.speed_limit_kmh == 70
    assert signal.location.carriageway == U


# -- snelheden --


def speeds():
    with fixture("trafficspeed-sample.xml") as fh:
        return parse_speed_measurements(fh)


def test_parseert_alle_meetlocaties():
    assert len(speeds()) == 6


def test_middelt_rijstrooksnelheden_gewogen_naar_aantal_voertuigen_en_telt_intensiteit_op():
    site = next(s for s in speeds() if s.site_id == "RWS01_MONIBAS_0021hrl0088ra")
    # 12 voertuigen à 23 km/u en 8 à 27 km/u: (276 + 216) / 20.
    assert site.average_speed_kmh == approx(24.6)
    assert site.flow_vehicles_per_hour == 1080
    assert site.measurement_time == "2026-08-28T07:00:00Z"


def test_negeert_ontbrekende_metingen():
    site = next(s for s in speeds() if s.site_id == "RWS01_MONIBAS_0091hrr0139ra")
    assert site.average_speed_kmh is None


def test_een_strook_zonder_voertuigen_trekt_het_gemiddelde_niet_omlaag():
    (site,) = parse_speed_measurements(
        xml("""<d2LogicalModel><siteMeasurements>
          <measurementSiteReference id="s1"/>
          <measuredValue index="1"><averageVehicleSpeed numberOfInputValuesUsed="30"><speed>110</speed></averageVehicleSpeed></measuredValue>
          <measuredValue index="2"><averageVehicleSpeed numberOfInputValuesUsed="1"><speed>60</speed></averageVehicleSpeed></measuredValue>
          <measuredValue index="3"><averageVehicleSpeed numberOfInputValuesUsed="0"><speed>0</speed></averageVehicleSpeed></measuredValue>
        </siteMeasurements></d2LogicalModel>""")
    )
    assert site.average_speed_kmh == approx((110.0 * 30 + 60.0) / 31)


def test_snelweglus_weegt_snelheid_per_strook_naar_de_intensiteit_ervoor():
    def value(i, body):
        return f'<measuredValue index="{i}"><measuredValue><basicData>{body}</basicData></measuredValue></measuredValue>'

    flow = "<vehicleFlow><vehicleFlowRate>{}</vehicleFlowRate></vehicleFlow>"
    speed = "<averageVehicleSpeed><speed>{}</speed></averageVehicleSpeed>"
    body = "".join(
        [
            value(1, flow.format(240)),
            value(2, speed.format(120)),
            value(3, flow.format(720)),
            value(4, speed.format(100)),
            value(5, flow.format(0)),
            value(6, speed.format(-1)),
        ]
    )
    (site,) = parse_speed_measurements(
        xml(
            f'<d2LogicalModel><siteMeasurements><measurementSiteReference id="RWS01_MONIBAS_0731hrl1125ra"/>'
            f"{body}</siteMeasurements></d2LogicalModel>"
        )
    )
    assert site.average_speed_kmh == approx((120.0 * 240 + 100.0 * 720) / 960)
    assert site.flow_vehicles_per_hour == 960
    # Per index de snelheid, alleen waar voertuigen reden; de strook komt uit de tabel.
    assert site.speeds_by_index == ((2, 120.0), (4, 100.0))


def test_waarden_met_data_error_tellen_nergens_mee():
    (site,) = parse_speed_measurements(
        xml("""<d2LogicalModel><siteMeasurements>
          <measurementSiteReference id="RWS01_MONICA_00D0020C9C2DD0070307"/>
          <measuredValue index="1"><measuredValue><basicData><vehicleFlow><dataError>true</dataError><vehicleFlowRate>0</vehicleFlowRate></vehicleFlow></basicData></measuredValue></measuredValue>
          <measuredValue index="2"><measuredValue><basicData><averageVehicleSpeed><dataError>true</dataError><speed>12</speed></averageVehicleSpeed></basicData></measuredValue></measuredValue>
        </siteMeasurements></d2LogicalModel>""")
    )
    assert site.average_speed_kmh is None
    # Geen geldige intensiteit is iets anders dan intensiteit 0 (lege weg).
    assert site.flow_vehicles_per_hour is None


# -- configuratietabel --


def table():
    with fixture("measurement-sample.xml") as fh:
        return parse_location_table(fh)


def test_parseert_alle_records_ook_kale():
    t = table()
    assert len(t) == 4
    assert t.get("PZH01_LUS_KAAL") is not None


def test_haalt_weg_kilometer_en_rijbaan_uit_de_naam_van_het_record():
    site = table().get("RWS01_MONIBAS_0021hrl0088ra")
    assert (site.road, site.kilometer, site.carriageway, site.name) == ("A2", 8.8, L, "A2 km 8.800 Li")
    assert (site.latitude, site.longitude) == (52.2215, 4.9662)


def test_begrijpt_ook_hmp_notatie_in_namen_van_niet_monibas_locaties():
    site = table().get("PZH01_MST_0629_01")
    assert (site.road, site.kilometer, site.carriageway) == ("N457", 4.75, L)


def test_naam_zonder_kilometer_laat_het_veld_leeg_resolve_vult_aan_uit_heuristiek():
    t = table()
    site = t.get("RWS01_MONIBAS_0091hrr0139ra")
    assert (site.road, site.kilometer, site.carriageway) == ("A9", None, R)
    assert t.resolve("RWS01_MONIBAS_0091hrr0139ra") == MeasurementLocation("A9", 13.9, R)


def _characteristic(index, lane, kind="trafficSpeed", vehicle="<vehicleType>anyVehicle</vehicleType>"):
    return (
        f'<measurementSpecificCharacteristics index="{index}"><measurementSpecificCharacteristics>'
        f"<specificLane>{lane}</specificLane><specificMeasurementValueType>{kind}</specificMeasurementValueType>"
        f"<specificVehicleCharacteristics>{vehicle}</specificVehicleCharacteristics>"
        f"</measurementSpecificCharacteristics></measurementSpecificCharacteristics>"
    )


def test_koppelt_snelheidsindex_aan_rijstrook_alleen_voor_alle_voertuigen():
    length_class = "<lengthCharacteristic><vehicleLength>5.6</vehicleLength></lengthCharacteristic>"
    characteristics = "".join(
        [
            _characteristic(1, "lane1", "trafficFlow"),
            _characteristic(2, "lane1"),
            _characteristic(3, "lane2", vehicle=length_class),
            _characteristic(4, "lane2"),
            _characteristic(6, "hardShoulder"),
        ]
    )
    t = parse_location_table(
        xml(f"""<d2LogicalModel><measurementSiteRecord id="RWS01_MONIBAS_0021hrl0088ra">
          <measurementSiteName><values><value lang="nl">A2 km 8.800 Li</value></values></measurementSiteName>
          {characteristics}
        </measurementSiteRecord></d2LogicalModel>""")
    )
    site = t.get("RWS01_MONIBAS_0021hrl0088ra")
    # Een spitsstrook komt rechts naast de hoogste strook.
    assert site.speed_lanes == ((2, 1), (4, 2), (6, 3))
    measurement = SpeedMeasurement(
        "RWS01_MONIBAS_0021hrl0088ra", 90.0, speeds_by_index=((2, 120.0), (6, 40.0))
    )
    assert measurement.lane_speeds(site) == ((1, 120.0), (3, 40.0))


def test_reistijdtrajecten_worden_overgeslagen_alleen_meetpunten_blijven():
    t = parse_location_table(
        xml("""<d2LogicalModel xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
          <measurementSiteRecord id="RWS01_MONIBAS_0281hrr0141ra">
            <measurementSiteName><values><value lang="nl">0281hrr0141ra</value></values></measurementSiteName>
            <measurementSiteLocation xsi:type="Point"><locationForDisplay><latitude>52.12289</latitude><longitude>5.34043</longitude></locationForDisplay></measurementSiteLocation>
          </measurementSiteRecord>
          <measurementSiteRecord id="RWS01_MONIBAS_0281hrr0137ra0">
            <measurementSiteName><values><value lang="nl">0281hrr0137ra0</value></values></measurementSiteName>
            <measurementSiteLocation xsi:type="ItineraryByIndexedLocations"><locationContainedInItinerary index="0"><location xsi:type="Linear"><locationForDisplay><latitude>52.12289</latitude><longitude>5.34043</longitude></locationForDisplay></location></locationContainedInItinerary></measurementSiteLocation>
          </measurementSiteRecord>
        </d2LogicalModel>""")
    )
    assert set(t.by_site_id) == {"RWS01_MONIBAS_0281hrr0141ra"}


# -- voorwaardelijke aanvragen --


def test_zonder_eerdere_respons_geen_voorwaardelijke_headers():
    assert ConditionalCache().request_headers(MATRIX_SIGNALS) == {}


def test_onthoudt_etag_en_last_modified_voor_de_volgende_aanvraag():
    cache = ConditionalCache()
    cache.remember(MATRIX_SIGNALS, '"abc123"', "Fri, 12 Sep 2026 09:00:00 GMT")
    assert cache.request_headers(MATRIX_SIGNALS) == {
        "If-None-Match": '"abc123"',
        "If-Modified-Since": "Fri, 12 Sep 2026 09:00:00 GMT",
    }


def test_stuurt_alleen_de_header_die_de_server_gaf():
    cache = ConditionalCache()
    cache.remember(MATRIX_SIGNALS, None, "Fri, 12 Sep 2026 09:00:00 GMT")
    assert set(cache.request_headers(MATRIX_SIGNALS)) == {"If-Modified-Since"}
    cache.remember(MATRIX_SIGNALS, '"xyz"', None)
    assert set(cache.request_headers(MATRIX_SIGNALS)) == {"If-None-Match"}


def test_een_respons_zonder_validators_wist_wat_er_bekend_was():
    cache = ConditionalCache()
    cache.remember(MATRIX_SIGNALS, '"abc"', None)
    assert cache.knows(MATRIX_SIGNALS)
    cache.remember(MATRIX_SIGNALS, None, None)
    assert not cache.knows(MATRIX_SIGNALS)
    assert cache.request_headers(MATRIX_SIGNALS) == {}


def test_feeds_worden_los_van_elkaar_bijgehouden():
    cache = ConditionalCache()
    cache.remember(MATRIX_SIGNALS, '"borden"', None)
    cache.remember(TRAFFIC_SPEED, '"snelheden"', None)
    assert cache.request_headers(MATRIX_SIGNALS)["If-None-Match"] == '"borden"'
    assert cache.request_headers(TRAFFIC_SPEED)["If-None-Match"] == '"snelheden"'
    assert cache.request_headers(SITUATIONS) == {}


def test_clear_vergeet_alles():
    cache = ConditionalCache()
    cache.remember(MATRIX_SIGNALS, '"abc"', None)
    cache.clear()
    assert cache.request_headers(MATRIX_SIGNALS) == {}


def test_feedresult_draagt_waarde_en_bytes():
    result = FeedResult("data", 1234)
    assert (result.value, result.bytes, result.modified) == ("data", 1234, True)
    assert NOT_MODIFIED.value is None
    assert not NOT_MODIFIED.modified
