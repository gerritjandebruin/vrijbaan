from pytest import approx

from vrijbaan.model import MatrixSignal, SignalAspect, SpeedMeasurement
from vrijbaan.ndw.client import NOT_MODIFIED, FeedResult
from vrijbaan.settings import Settings
from vrijbaan.state import FeedState, seconds_until_next

MINUTE = 1_795_948_800.0  # een hele minuut


def test_haalt_op_vlak_na_het_publicatiemoment():
    assert seconds_until_next(MINUTE, 60, 13) == approx(13)
    assert seconds_until_next(MINUTE + 12.5, 60, 13) == approx(0.5)
    # Net voorbij het moment: de volgende minuut.
    assert seconds_until_next(MINUTE + 14, 60, 13) == approx(59)
    assert seconds_until_next(MINUTE + 13, 60, 13) == approx(60)


def test_een_ander_interval_blijft_aan_dezelfde_offset_vast():
    assert seconds_until_next(MINUTE + 14, 30, 13) == approx(29)


class FakeClient:
    bytes_downloaded = 0

    def __init__(self, signals, speeds):
        self.signals, self.speeds = signals, speeds

    def fetch_matrix_signals_if_changed(self):
        return self.signals

    def fetch_speed_measurements_if_changed(self):
        return self.speeds


def test_een_ronde_meldt_per_feed_of_er_iets_nieuws_was():
    signals = FeedResult([MatrixSignal("bord", SignalAspect.RED_CROSS)], 10, published_at=MINUTE + 11)
    state = FeedState(Settings(), client=FakeClient(signals, NOT_MODIFIED))
    assert state.refresh() == (True, False)
    assert state.snapshot.signals_published_at == MINUTE + 11
    assert state.snapshot.speeds_published_at is None
    assert len(state.snapshot.closures) == 1


def test_een_304_laat_de_vorige_stand_staan():
    speeds = FeedResult([SpeedMeasurement("RWS01_MONIBAS_0021hrl0088ra", 30.0, 100)], 10, MINUTE + 10)
    client = FakeClient(NOT_MODIFIED, speeds)
    state = FeedState(Settings(), client=client)
    state.refresh()
    client.speeds = NOT_MODIFIED
    assert state.refresh() == (False, False)
    assert len(state.snapshot.measurements) == 1
    assert state.snapshot.speeds_published_at == MINUTE + 10


def test_alleen_de_gevraagde_feeds_worden_opgehaald():
    class Counting(FakeClient):
        calls = 0

        def fetch_matrix_signals_if_changed(self):
            self.calls += 1
            return super().fetch_matrix_signals_if_changed()

    client = Counting(NOT_MODIFIED, NOT_MODIFIED)
    state = FeedState(Settings(), client=client)
    assert state.refresh(fetch_signals=False) == (False, False)
    assert client.calls == 0


def test_een_weigering_van_ndw_wordt_herkend():
    import httpx
    import pytest

    from vrijbaan.ndw import NdwClient, NdwRateLimited

    def answer(request):
        return httpx.Response(429, headers={"Retry-After": "120"})

    client = NdwClient(http=httpx.Client(transport=httpx.MockTransport(answer)))
    with pytest.raises(NdwRateLimited) as raised:
        client.fetch_matrix_signals_if_changed()
    assert raised.value.retry_after == 120
