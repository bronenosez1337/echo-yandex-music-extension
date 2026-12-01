from yandex_music import Client


def track_title(token: str, track_id: str):
    tracks = Client(token).init().tracks([track_id])
    return tracks[0].title if tracks else None
