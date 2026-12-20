"""Feedback: iedereen kan melden, alleen met het token lezen."""

import json

from fastapi.testclient import TestClient

from vrijbaan.api import create_app
from vrijbaan.feedback import MAX_ENTRY_BYTES, FeedbackStore, read_token
from vrijbaan.settings import Settings
from vrijbaan.state import FeedState

TOKEN = "een-lang-genoeg-token-123"


def client_for(tmp_path, token: str | None = TOKEN) -> TestClient:
    if token:
        (tmp_path / "options.json").write_text(json.dumps({"feedback_token": token}))
    return TestClient(create_app(FeedState(Settings(data_dir=tmp_path)), background=False))


def test_melding_komt_in_het_bestand_en_is_met_het_token_te_lezen(tmp_path):
    with client_for(tmp_path) as client:
        sent = client.post(
            "/api/feedback",
            json={
                "text": "  Bord toonde 50, er stond niets  ",
                "category": "sign",
                "client": "android",
                "version": "0.1.25",
                "lat": 52.09,
                "lon": 5.12,
                "ahead": {"status": "on_road", "position": {"road": "A2", "km": 61.3}},
            },
        )
        assert sent.status_code == 201
        assert client.get("/api/health").json()["feedback"] == 1
        body = client.get("/api/feedback", headers={"Authorization": f"Bearer {TOKEN}"}).json()
    (entry,) = body["feedback"]
    assert entry["id"] == sent.json()["id"]
    assert entry["text"] == "Bord toonde 50, er stond niets"
    assert entry["ahead"]["position"]["road"] == "A2"
    assert entry["received_at"] > 0


def test_lezen_zonder_of_met_een_fout_token_bestaat_niet(tmp_path):
    with client_for(tmp_path) as client:
        assert client.get("/api/feedback").status_code == 404
        assert client.get("/api/feedback", headers={"Authorization": "Bearer fout"}).status_code == 404
    with client_for(tmp_path / "zonder", token=None) as client:
        assert client.get("/api/feedback", headers={"Authorization": "Bearer "}).status_code == 404


def test_een_lege_melding_of_een_onbekende_client_wordt_geweigerd(tmp_path):
    with client_for(tmp_path) as client:
        assert client.post("/api/feedback", json={"text": "   ", "client": "web"}).status_code == 422
        assert client.post("/api/feedback", json={"text": "hoi", "client": "tv"}).status_code == 422
        assert client.post("/api/feedback", json={"text": "hoi", "client": "ios"}).status_code == 201
        assert client.post("/api/feedback", json={"category": "jam", "client": "web"}).status_code == 201


def test_te_groot_antwoord_valt_weg_maar_de_melding_blijft(tmp_path):
    store = FeedbackStore(tmp_path / "feedback.jsonl")
    store.add({"text": "groot", "ahead": {"x": "a" * MAX_ENTRY_BYTES}})
    (entry,) = store.entries()
    assert entry["ahead"] is None and entry["ahead_dropped"]


def test_since_geeft_alleen_nieuwere_meldingen(tmp_path):
    store = FeedbackStore(tmp_path / "feedback.jsonl")
    store.add({"text": "oud"}, now=100.0)
    store.add({"text": "nieuw"}, now=200.0)
    assert [e["text"] for e in store.entries(since=150.0)] == ["nieuw"]
    assert store.count() == 2


def test_een_kort_token_telt_niet(tmp_path, monkeypatch):
    monkeypatch.delenv("VRIJBAAN_FEEDBACK_TOKEN", raising=False)
    (tmp_path / "options.json").write_text(json.dumps({"feedback_token": "kort"}))
    assert read_token(tmp_path) is None
    (tmp_path / "options.json").write_text(json.dumps({"feedback_token": ""}))
    assert read_token(tmp_path) is None
