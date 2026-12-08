"""Small, self-hosted extractor for public Facebook video URLs only."""
from __future__ import annotations

import re
import tempfile
from pathlib import Path
from urllib.parse import urlparse

import yt_dlp
from fastapi import FastAPI, HTTPException, Query
from fastapi.responses import FileResponse
from starlette.background import BackgroundTask

app = FastAPI(title="AV Sync Player Extractor", version="1.0.0")
ALLOWED_HOSTS = {"facebook.com", "www.facebook.com", "m.facebook.com", "web.facebook.com", "fb.watch"}


def validate_video_url(raw_url: str) -> str:
    parsed = urlparse(raw_url.strip())
    host = (parsed.hostname or "").lower()
    if parsed.scheme not in {"http", "https"} or not any(
        host == allowed or host.endswith("." + allowed) for allowed in ALLOWED_HOSTS
    ):
        raise HTTPException(status_code=400, detail="مسموح بروابط فيديوهات Facebook العامة فقط")
    return raw_url.strip()


def base_options() -> dict:
    return {
        "quiet": True,
        "no_warnings": True,
        "noplaylist": True,
        "skip_download": True,
        "extractor_retries": 1,
        "socket_timeout": 20,
    }


@app.get("/health")
def health():
    return {"status": "ok", "service": "AV Sync Player Extractor"}


@app.get("/extract")
def extract(url: str = Query(..., min_length=10, max_length=2048)):
    video_url = validate_video_url(url)
    try:
        with yt_dlp.YoutubeDL(base_options()) as ydl:
            info = ydl.extract_info(video_url, download=False)
        formats = []
        seen = set()
        for item in info.get("formats", []):
            # Return only directly playable MP4 formats containing both audio and video.
            if item.get("ext") != "mp4" or item.get("vcodec") in (None, "none"):
                continue
            if item.get("acodec") in (None, "none"):
                continue
            height = int(item.get("height") or 0)
            direct_url = item.get("url")
            format_id = str(item.get("format_id") or "")
            if not height or not direct_url or not format_id or (height, format_id) in seen:
                continue
            seen.add((height, format_id))
            formats.append({
                "format_id": format_id,
                "height": height,
                "ext": "mp4",
                "url": direct_url,
            })
        formats.sort(key=lambda f: (f["height"], f["format_id"]), reverse=True)
        return {"title": info.get("title") or "Facebook video", "formats": formats}
    except HTTPException:
        raise
    except Exception as exc:
        message = str(exc)
        if "login" in message.lower() or "private" in message.lower() or "not available" in message.lower():
            raise HTTPException(status_code=422, detail="الفيديو غير متاح للعامة أو يتطلب تسجيل دخول")
        raise HTTPException(status_code=422, detail="تعذر استخراج الفيديو. قد يكون الرابط غير عام أو غير مدعوم.")


@app.get("/download")
def download(
    url: str = Query(..., min_length=10, max_length=2048),
    height: int = Query(..., ge=144, le=4320),
):
    video_url = validate_video_url(url)
    temp_dir = tempfile.TemporaryDirectory(prefix="avsync_")
    output_template = str(Path(temp_dir.name) / "video.%(ext)s")
    options = {
        "quiet": True,
        "no_warnings": True,
        "noplaylist": True,
        "format": f"bestvideo[height<={height}]+bestaudio/best[height<={height}]",
        "merge_output_format": "mp4",
        "postprocessors": [{"key": "FFmpegVideoRemuxer", "preferedformat": "mp4"}],
        "outtmpl": output_template,
        "max_filesize": 2 * 1024 * 1024 * 1024,
        "socket_timeout": 30,
    }
    try:
        with yt_dlp.YoutubeDL(options) as ydl:
            ydl.download([video_url])
        candidates = list(Path(temp_dir.name).glob("video.*"))
        if not candidates:
            raise RuntimeError("لم يتم إنشاء ملف الفيديو")
        file_path = candidates[0]
        # yt-dlp can retain a different extension if a source cannot be remuxed.
        safe_name = re.sub(r"[^\w\- ]+", "_", file_path.stem).strip() or "facebook_video"
        return FileResponse(
            file_path,
            media_type="video/mp4",
            filename=f"{safe_name}_{height}p.mp4",
            background=BackgroundTask(temp_dir.cleanup),
        )
    except Exception:
        temp_dir.cleanup()
        raise HTTPException(status_code=422, detail="فشل تجهيز MP4. تأكد أن FFmpeg مثبت وأن الفيديو عام ومتاح.")
