import os
import re

# yt-dlp and Python need a CA bundle on Android. certifi has one.
try:
    import certifi

    os.environ.setdefault("SSL_CERT_FILE", certifi.where())
    os.environ.setdefault("REQUESTS_CA_BUNDLE", certifi.where())
except Exception:
    pass

import yt_dlp

BASE_OPTS = {
    "quiet": True,
    "no_warnings": True,
    "noplaylist": True,
    "skip_download": True,
    "socket_timeout": 20,
}


def _extract(url, extra=None):
    opts = dict(BASE_OPTS)
    if extra:
        opts.update(extra)
    with yt_dlp.YoutubeDL(opts) as ydl:
        return ydl.extract_info(url, download=False)


def _size(fmt):
    return fmt.get("filesize") or fmt.get("filesize_approx") or 0


def _best_audio(formats):
    usable = [
        f for f in formats
        if f.get("acodec") not in (None, "none")
        and f.get("vcodec") in (None, "none")
        and str(f.get("protocol", "https")).startswith("http")
    ]
    if not usable:
        return None
    usable.sort(key=lambda f: (f.get("ext") == "m4a", f.get("abr") or 0), reverse=True)
    return usable[0]


def _best_video(formats, resolution=""):
    usable = [
        f for f in formats
        if f.get("vcodec") not in (None, "none")
        and f.get("acodec") in (None, "none")
        and f.get("ext") == "mp4"
        and str(f.get("protocol", "https")).startswith("http")
    ]
    if not usable:
        return None
    if resolution:
        wanted = int(re.sub(r"\D", "", resolution) or 0)
        if wanted:
            lower = [f for f in usable if (f.get("height") or 0) <= wanted]
            if lower:
                usable = lower
    usable.sort(key=lambda f: f.get("height") or 0, reverse=True)
    return usable[0]


def _headers(*formats):
    """The headers yt-dlp used, as "Name: value" lines. YouTube checks them."""
    merged = {}
    for fmt in formats:
        for key, value in (fmt.get("http_headers") or {}).items():
            merged[key] = value
    return "\n".join("%s: %s" % (key, value) for key, value in merged.items())


def _pick(info, mode, resolution=""):
    """Build [ok, error, title, video_url, video_size, audio_url, audio_size, ext, headers]."""
    title = info.get("title") or ""
    formats = info.get("formats") or []

    audio = _best_audio(formats)
    if audio is None:
        return [False, "No audio format found", title, "", 0, "", 0, ""]

    if mode == "audio":
        return [
            True, "", title,
            "", 0,
            audio.get("url") or "", _size(audio),
            audio.get("ext") or "m4a",
            _headers(audio),
        ]

    video = _best_video(formats, resolution)
    if video is None:
        return [False, "No MP4 video format found", title, "", 0, "", 0, ""]

    return [
        True, "", title,
        video.get("url") or "", _size(video),
        # Merge with m4a audio, so FFmpeg gets a clean MP4 result.
        audio.get("url") or "", _size(audio),
        "mp4",
        _headers(video, audio),
    ]


def get_download_info(youtube_link, mode, resolution=""):
    """Stream links for one known video link."""
    try:
        return _pick(_extract(youtube_link), mode, resolution)
    except Exception as e:
        return [False, str(e), "", "", 0, "", 0, ""]


def get_playlist_items(playlist_url):
    """Return "link\ntitle" strings for every video in the playlist."""
    try:
        info = _extract(playlist_url, {"noplaylist": False, "extract_flat": True})
        entries = info.get("entries") or []
        items = []
        for entry in entries:
            link = entry.get("url") or entry.get("webpage_url") or ""
            if link and not link.startswith("http"):
                link = "https://www.youtube.com/watch?v=" + link
            if link:
                items.append(link + "\n" + (entry.get("title") or ""))
        return items
    except Exception:
        return []


def clean_query(query):
    """Make a simpler search text, for when the exact title finds nothing."""
    text = re.sub(r"[\(\[\{].*?[\)\]\}]", " ", query)
    text = re.sub(
        r"\b(official|video|audio|lyrics|lyric|hd|hq|mv|m/v|remastered|4k|full song)\b",
        " ",
        text,
        flags=re.I,
    )
    text = re.sub(r"[^\w\s]", " ", text)
    text = re.sub(r"\s+", " ", text).strip()
    return text


def _attempts(query):
    attempts = []
    for candidate in (query, clean_query(query), " ".join(query.split()[:5])):
        candidate = candidate.strip()
        if candidate and candidate not in attempts:
            attempts.append(candidate)
    return attempts


def resolve_query(query, mode, resolution=""):
    """Search one song name and return its stream links.

    Results: [ok, error, title, video_url, video_size, audio_url, audio_size, ext, used_query]
    """
    last_error = ""
    for candidate in _attempts(query):
        try:
            info = _extract("ytsearch1:" + candidate)
            entries = info.get("entries") or []
            if not entries:
                continue
            entry = entries[0]
            if not entry.get("formats"):
                page = entry.get("webpage_url") or ""
                if not page and entry.get("id"):
                    page = "https://www.youtube.com/watch?v=" + entry["id"]
                if not page:
                    continue
                entry = _extract(page)
            picked = _pick(entry, mode, resolution)
            if picked[0]:
                return picked + [candidate]
            last_error = picked[1]
        except Exception as e:
            last_error = str(e)
            print("resolve_query failed for %r: %s" % (candidate, last_error))

    return [False, last_error, "", "", 0, "", 0, "", ""]


def _seconds(entry):
    value = entry.get("duration")
    return int(value) if isinstance(value, (int, float)) and value > 0 else 0


def _rows(items):
    rows = []
    for link, title, channel, seconds in items:
        text = ""
        if seconds > 0:
            minutes, rest = divmod(seconds, 60)
            hours, minutes = divmod(minutes, 60)
            text = (
                "%d:%02d:%02d" % (hours, minutes, rest)
                if hours
                else "%d:%02d" % (minutes, rest)
            )
        rows.append(link + "\n" + title + "\n" + channel + "\n" + text)
    return rows


def _drop_long(items):
    short = [item for item in items if 0 < item[3] <= 1200]
    return short if short else items


def _flat_options(candidate, limit):
    """Fast search. Some devices return nothing here, so the caller retries."""
    try:
        info = _extract(
            "ytsearch%d:%s" % (limit, candidate),
            {"extract_flat": "in_playlist"},
        )
    except Exception as e:
        print("flat search error: %s" % e)
        return []
    entries = info.get("entries") or []
    print("flat search entries: %d" % len(entries))
    items = []
    for entry in entries:
        link = entry.get("url") or entry.get("webpage_url") or ""
        if not link and entry.get("id"):
            link = "https://www.youtube.com/watch?v=" + str(entry["id"])
        if link and not link.startswith("http"):
            link = "https://www.youtube.com/watch?v=" + link
        if not link:
            continue
        items.append((
            link,
            entry.get("title") or "",
            entry.get("channel") or entry.get("uploader") or "",
            _seconds(entry),
        ))
    print("flat search usable: %d" % len(items))
    return _rows(_drop_long(items))


def _full_options(candidate, limit):
    """The same full lookup that downloading uses. Slower, but reliable."""
    try:
        info = _extract("ytsearch%d:%s" % (min(limit, 5), candidate))
    except Exception as e:
        print("full search error: %s" % e)
        return []
    entries = info.get("entries") or []
    print("full search entries: %d" % len(entries))
    items = []
    for entry in entries:
        link = entry.get("webpage_url") or ""
        if not link and entry.get("id"):
            link = "https://www.youtube.com/watch?v=" + str(entry["id"])
        if not link:
            continue
        items.append((
            link,
            entry.get("title") or "",
            entry.get("channel") or entry.get("uploader") or "",
            _seconds(entry),
        ))
    print("full search usable: %d" % len(items))
    return _rows(_drop_long(items))


def search_options(query, limit=8):
    """Return the first results as "link\ntitle\nchannel\nduration" strings."""
    last_error = ""
    for candidate in _attempts(query):
        rows = _flat_options(candidate, limit)
        if rows:
            return rows
        rows = _full_options(candidate, limit)
        if rows:
            return rows
        last_error = "The search returned nothing for \"%s\"" % candidate
    return ["ERROR: " + last_error] if last_error else ["ERROR: The search returned nothing"]
