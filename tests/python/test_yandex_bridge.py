import os
import sys
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / "ext-android/src/main/python"))
import yandex_bridge


class TrackTitleTest(unittest.TestCase):
    @patch.object(yandex_bridge, "Client")
    def test_returns_track_title(self, client):
        tracks = client.return_value.init.return_value.tracks
        tracks.return_value = [SimpleNamespace(title="Test track")]

        self.assertEqual(yandex_bridge.track_title("dummy-token", "123"), "Test track")
        client.assert_called_once_with("dummy-token")
        tracks.assert_called_once_with(["123"])

    def test_fetches_real_track_title(self):
        token = os.environ.get("YANDEX_MUSIC_TOKEN", "").strip()
        track_id = os.environ.get("YANDEX_MUSIC_TRACK_ID", "").strip()
        if not token or not track_id:
            self.skipTest("Set YANDEX_MUSIC_TOKEN and YANDEX_MUSIC_TRACK_ID")

        try:
            title = yandex_bridge.track_title(token, track_id)
        except Exception as exc:
            self.fail(f"Yandex Music request failed ({type(exc).__name__})")
        self.assertTrue(title and title.strip(), "The API returned no track title")
        print(f"\nTrack title: {title}")
