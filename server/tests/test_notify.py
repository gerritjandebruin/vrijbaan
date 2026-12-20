"""Pushbericht bij nieuwe feedback: alleen met een notify-actie, en niet vaker dan eens per minuut."""

import json
import threading

from fastapi.testclient import TestClient

from vrijbaan.api import create_app
from vrijbaan.notify import FeedbackNotifier, describe, read_notify_service
from vrijbaan.settings import Settings
from vrijbaan.state import FeedState


class Recorder:
    def __init__(self):
        self.sent: list[tuple[str, dict]] = []
        self.event = threading.Event()

    def __call__(self, service, payload):
        self.sent.append((service, payload))
        self.event.set()

    def wait(self, count: int = 1) -> None:
        for _ in range(100):
            if len(self.sent) >= count:
                return
            self.event.wait(0.05)
            self.event.clear()
        raise AssertionError(f"verwacht {count} berichten, kreeg {len(self.sent)}")


def options(tmp_path, **values):
    (tmp_path / "options.json").write_text(json.dumps(values))


def test_naam_van_de_notify_actie(tmp_path, monkeypatch):
    monkeypatch.delenv("VRIJBAAN_FEEDBACK_NOTIFY", raising=False)
    assert read_notify_service(tmp_path) is None
    options(tmp_path, feedback_notify="")
    assert read_notify_service(tmp_path) is None
    options(tmp_path, feedback_notify=" notify.mobile_app_fairphone_6_gj ")
    assert read_notify_service(tmp_path) == "mobile_app_fairphone_6_gj"
    options(tmp_path, feedback_notify="../states/x")
    assert read_notify_service(tmp_path) is None
    monkeypatch.setenv("VRIJBAAN_FEEDBACK_NOTIFY", "telefoon")
    assert read_notify_service(tmp_path) == "telefoon"


def test_beschrijving_noemt_categorie_plek_tekst_en_afzender():
    entry = {
        "category": "sign",
        "text": "Bord toonde 50",
        "client": "android",
        "version": "0.2.0",
        "ahead": {"position": {"road": "A2", "km": 45.31, "carriageway": "R"}},
    }
    assert describe(entry) == "[bord] A2 km 45.3 Re: Bord toonde 50 (android 0.2.0)"
    assert describe({"category": "mark", "client": "web"}) == "[markering] (web)"
    assert len(describe({"text": "x" * 2000, "client": "web"})) == 300


def test_feedback_stuurt_een_pushbericht(tmp_path, monkeypatch):
    monkeypatch.delenv("VRIJBAAN_FEEDBACK_NOTIFY", raising=False)
    options(tmp_path, feedback_notify="mobile_app_fairphone_6_gj")
    recorder = Recorder()
    with TestClient(create_app(FeedState(Settings(data_dir=tmp_path)), background=False)) as client:
        client.app.state.notifier._send = recorder
        assert client.post("/api/feedback", json={"text": "hoi", "client": "web"}).status_code == 201
        recorder.wait()
    ((service, payload),) = recorder.sent
    assert service == "mobile_app_fairphone_6_gj"
    assert payload["title"] == "Vrijbaan: nieuwe feedback"
    assert payload["message"] == "hoi (web)"


def test_zonder_notify_actie_geen_bericht(tmp_path, monkeypatch):
    monkeypatch.delenv("VRIJBAAN_FEEDBACK_NOTIFY", raising=False)
    sent = []
    notifier = FeedbackNotifier(tmp_path, send=lambda *a: sent.append(a))
    notifier.notify({"text": "hoi", "client": "web"})
    assert sent == []


def test_meldingen_kort_na_elkaar_gaan_samen_in_een_bericht(tmp_path, monkeypatch):
    monkeypatch.delenv("VRIJBAAN_FEEDBACK_NOTIFY", raising=False)
    options(tmp_path, feedback_notify="telefoon")
    recorder = Recorder()
    notifier = FeedbackNotifier(tmp_path, send=recorder, min_interval=0.3)
    notifier.notify({"text": "een", "client": "web"})
    recorder.wait(1)
    for text in ("twee", "drie", "vier", "vijf"):
        notifier.notify({"text": text, "client": "web"})
    assert len(recorder.sent) == 1
    recorder.wait(2)
    title, message = recorder.sent[1][1]["title"], recorder.sent[1][1]["message"]
    assert title == "Vrijbaan: 4 nieuwe meldingen"
    assert message.splitlines() == ["drie (web)", "vier (web)", "vijf (web)", "en nog 1"]


def test_mislukt_bericht_raakt_de_feedback_niet(tmp_path, monkeypatch):
    monkeypatch.delenv("VRIJBAAN_FEEDBACK_NOTIFY", raising=False)
    monkeypatch.delenv("SUPERVISOR_TOKEN", raising=False)
    options(tmp_path, feedback_notify="telefoon")
    with TestClient(create_app(FeedState(Settings(data_dir=tmp_path)), background=False)) as client:
        assert client.post("/api/feedback", json={"text": "hoi", "client": "web"}).status_code == 201
