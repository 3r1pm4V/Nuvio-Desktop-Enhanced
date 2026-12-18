"""Smoke-test packaged libmpv with self-created (not third-party) HLS media.
The test fixtures are a two-second 64x64 blue H.264 video and a copy encrypted
with a public, test-only AES-128 CBC key. No network calls outside loopback.
"""
import argparse
import base64
import ctypes as c
import http.server
import os
from pathlib import Path
import tempfile
import threading
import time

CLEAR = """R0AREABC8CUAAcEAAP8B/wAB/IAUSBIBBkZGbXBlZwlTZXJ2aWNlMDF3fEPK////////////////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
//////////////////////9HQAAQAACwDQABwQAAAAHwACqxBLL/////////////////////////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
/////////////////////////////////////////////0dQABAAArASAAHBAADhAPAAG+EA8AAV
vU1W////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////R0EAMAdQ
AAB7DH4AAAAB4AAAgIAFIQAH2GEAAAABCfAAAAABZ0LACtoQmwEQAAADABAAAAMAgPEiagAAAAFo
zg/IAAABBgX//03cRem95tlIt5Ys2CDZI+7veDI2NCAtIGNvcmUgMTY0IHIzMTA4IDMxZTE5Zjkg
LSBILjI2NC9NUEVHLTQgQVZDIGNvZGVjIC0gQ29weWxlZnQgMjAwMy0yMDIzIC0gaHR0cDovL3d3
dy52aWRlb2xhbi5HAQARb3JnL3gyNjQuaHRtbCAtIG9wdGlvbnM6IGNhYmFjPTAgcmVmPTEgZGVi
bG9jaz0wOjA6MCBhbmFseXNlPTA6MCBtZT1kaWEgc3VibWU9MCBwc3k9MSBwc3lfcmQ9MS4wMDow
LjAwIG1peGVkX3JlZj0wIG1lX3JhbmdlPTE2IGNocm9tYV9tZT0xIHRyZWxsaXM9MCA4eDhkY3Q9
MCBjcW09MCBkZWFkem9uZT0yMSwxMSBmYXN0X0cBABJwc2tpcD0xIGNocm9tYV9xcF9vZmZzZXQ9
MCB0aHJlYWRzPTIgbG9va2FoZWFkX3RocmVhZHM9MSBzbGljZWRfdGhyZWFkcz0wIG5yPTAgZGVj
aW1hdGU9MSBpbnRlcmxhY2VkPTAgYmx1cmF5X2NvbXBhdD0wIGNvbnN0cmFpbmVkX2ludHJhPTAg
YmZyYW1lcz0wIHdlaWdodHA9MCBrZXlpbnQ9NCBrZXlpbnRfbWluPTEgc2NlRwEAMysA////////
////////////////////////////////////////////////bmVjdXQ9MCBpbnRyYV9yZWZyZXNo
PTAgcmM9Y3JmIG1idHJlZT0wIGNyZj0yMy4wIHFjb21wPTAuNjAgcXBtaW49MCBxcG1heD02OSBx
cHN0ZXA9NCBpcF9yYXRpbz0xLjQwIGFxPTAAgAAAAWWIhDoRigACMXHAAEPKOAAIBcnJyddddddd
dddddeBHQAARAACwDQABwQAAAAHwACqxBLL/////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
/////////////////////////////0dQABEAArASAAHBAADhAPAAG+EA8AAVvU1W////////////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////R0EANJkQAACm/n4A////////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
//////////////////////////////////8AAAHgAACAgAUhAAmIKQAAAAEJ8AAAAAFBmiAUoIxH
QBERAELwJQABwQAA/wH/AAH8gBRIEgEGRkZtcGVnCVNlcnZpY2UwMXd8Q8r/////////////////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
/////////////////////0dAABIAALANAAHBAAAAAfAAKrEEsv//////////////////////////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////R1AAEgACsBIAAcEAAOEA8AAb4QDwABW9
TVb/////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
//////////////////////////////////////////////////////////////////9HQQA1mRAA
ANLwfgD/////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
/////////////////////////////////////////////////wAAAeAAAICABSEACzfxAAAAAQnw
AAAAAUGaQBWgjEdAABMAALANAAHBAAAAAfAAKrEEsv//////////////////////////////////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////R1AAEwACsBIAAcEAAOEA8AAb4QDwABW9TVb/////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
//////////////////////////////////////////////////////////9HQQA2mRAAAP7ifgD/
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
/////////////////////////////////////////wAAAeAAAICABSEAC+e5AAAAAQnwAAAAAUGa
YBWgjEdAERIAQvAlAAHBAAD/Af8AAfyAFEgSAQZGRm1wZWcJU2VydmljZTAxd3xDyv//////////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
////////////////////////////R0AAFAAAsA0AAcEAAAAB8AAqsQSy////////////////////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
//////////////////////////////////////////////////9HUAAUAAKwEgABwQAA4QDwABvh
APAAFb1NVv//////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
/////////////////////////////////////////////////////////////////////////0dB
ADdeUAABKtR+AP//////////////////////////////////////////////////////////////
/////////////////////////////////////////////////////wAAAeAAAICABSEADZeBAAAA
AQnwAAAAAWdCwAraEJsBEAAAAwAQAAADAIDxImoAAAABaM4PyAAAAWWIggE6EYoAA1fxwABbWjgA
CHzJycnXXXXXXXXXXXXgR0AAFQAAsA0AAcEAAAAB8AAqsQSy////////////////////////////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
//////////////////////////////////////////9HUAAVAAKwEgABwQAA4QDwABvhAPAAFb1N
Vv//////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
/////////////////////////////////////////////////////////////////0dBADiZEAAB
VsZ+AP//////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////AAAB4AAAgIAFIQAPR0kAAAABCfAA
AAABQZogFaCMR0AREwBC8CUAAcEAAP8B/wAB/IAUSBIBBkZGbXBlZwlTZXJ2aWNlMDF3fEPK////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
//////////////////////////////////9HQAAWAACwDQABwQAAAAHwACqxBLL/////////////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
/////////////////////////////////////////////////////////0dQABYAArASAAHBAADh
APAAG+EA8AAVvU1W////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
////R0EAOZkQAAGCuH4A////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
//////////////////////////////////////////////////////////////8AAAHgAACAgAUh
AA/3EQAAAAEJ8AAAAAFBmkAVoIxHQAAXAACwDQABwQAAAAHwACqxBLL/////////////////////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
/////////////////////////////////////////////////0dQABcAArASAAHBAADhAPAAG+EA
8AAVvU1W////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////R0EA
OpkQAAGuqn4A////////////////////////////////////////////////////////////////
////////////////////////////////////////////////////////////////////////////
//////////////////////////////////////////////////////8AAAHgAACAgAUhABGm2QAA
AAEJ8AAAAAFBmmAVoIw="""
ENCRYPTED = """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
nzTGdIBaoG8PDxPtbNfY402gKQk7OO+Ytz0="""
TEST_KEY = bytes.fromhex("00112233445566778899aabbccddeeff")
PLAYLIST = "#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:2\n#EXT-X-MEDIA-SEQUENCE:0\n"
END = "#EXTINF:2.0,\n{segment}\n#EXT-X-ENDLIST\n"


class Event(c.Structure):
    _fields_ = [("event_id", c.c_int), ("error", c.c_int),
                ("reply_userdata", c.c_uint64), ("data", c.c_void_p)]


class EndFile(c.Structure):
    _fields_ = [("reason", c.c_int), ("error", c.c_int)]


def bind(path):
    lib = c.CDLL(str(path))
    lib.mpv_create.argtypes = []
    lib.mpv_create.restype = c.c_void_p
    lib.mpv_initialize.argtypes = [c.c_void_p]
    lib.mpv_initialize.restype = c.c_int
    lib.mpv_set_option_string.argtypes = [c.c_void_p, c.c_char_p, c.c_char_p]
    lib.mpv_set_option_string.restype = c.c_int
    lib.mpv_command.argtypes = [c.c_void_p, c.POINTER(c.c_char_p)]
    lib.mpv_command.restype = c.c_int
    lib.mpv_wait_event.argtypes = [c.c_void_p, c.c_double]
    lib.mpv_wait_event.restype = c.POINTER(Event)
    lib.mpv_get_property.argtypes = [c.c_void_p, c.c_char_p, c.c_int, c.c_void_p]
    lib.mpv_get_property.restype = c.c_int
    lib.mpv_terminate_destroy.argtypes = [c.c_void_p]
    lib.mpv_terminate_destroy.restype = None
    return lib


def check(code, action):
    if code < 0:
        raise RuntimeError(f"{action} failed: mpv error {code}")


def play(lib, url):
    handle = lib.mpv_create()
    if not handle:
        raise RuntimeError("mpv_create failed")
    try:
        for name, value in (("config", "no"), ("vo", "null"), ("ao", "null"),
                            ("hwdec", "no"), ("terminal", "no"), ("idle", "yes"),
                            ("keep-open", "no"), ("ytdl", "no")):
            check(lib.mpv_set_option_string(handle, name.encode(), value.encode()), name)
        check(lib.mpv_initialize(handle), "initialize")
        cmd = (c.c_char_p * 3)(b"loadfile", url.encode(), None)
        check(lib.mpv_command(handle, cmd), "loadfile")
        deadline = time.monotonic() + 25
        loaded = restarted = False
        furthest = 0.0
        while time.monotonic() < deadline:
            event = lib.mpv_wait_event(handle, 0.1).contents
            if event.event_id == 8:  # MPV_EVENT_FILE_LOADED
                loaded = True
            elif event.event_id == 21:  # MPV_EVENT_PLAYBACK_RESTART
                restarted = True
            elif event.event_id == 7:  # MPV_EVENT_END_FILE
                result = c.cast(event.data, c.POINTER(EndFile)).contents
                if result.reason != 0 or result.error < 0:
                    raise RuntimeError(f"ended early: reason={result.reason}, error={result.error}")
                if not (loaded and restarted and furthest >= 0.5):
                    raise RuntimeError(f"no demonstrated playback: loaded={loaded}, "
                                       f"restarted={restarted}, position={furthest}")
                return
            elif event.event_id == 1:
                raise RuntimeError("mpv shut down before playback")
            position = c.c_double()
            if lib.mpv_get_property(handle, b"time-pos", 5, c.byref(position)) >= 0:
                furthest = max(furthest, position.value)
        raise RuntimeError("libmpv playback timed out")
    finally:
        lib.mpv_terminate_destroy(handle)


def run(dll):
    # Keep the DLL search-directory handle alive until all mpv instances exit.
    with os.add_dll_directory(str(dll.parent)):
        lib = bind(dll)
        with tempfile.TemporaryDirectory(prefix="nuvio-hls-probe-") as tmp:
            root = Path(tmp)
            (root / "clear.ts").write_bytes(base64.b64decode(CLEAR))
            (root / "encrypted.ts").write_bytes(base64.b64decode(ENCRYPTED))
            (root / "key.bin").write_bytes(TEST_KEY)
            (root / "clear.m3u8").write_text(PLAYLIST + END.format(segment="clear.ts"), encoding="ascii")
            (root / "aes.m3u8").write_text(
                PLAYLIST + '#EXT-X-KEY:METHOD=AES-128,URI="key.bin",IV=0x00000000000000000000000000000001\n'
                + END.format(segment="encrypted.ts"), encoding="ascii")
            requested = []

            class Handler(http.server.SimpleHTTPRequestHandler):
                extensions_map = {**http.server.SimpleHTTPRequestHandler.extensions_map,
                                  ".m3u8": "application/vnd.apple.mpegurl", ".ts": "video/mp2t"}
                def __init__(self, *args, **kwargs):
                    super().__init__(*args, directory=tmp, **kwargs)
                def do_GET(self):
                    requested.append(self.path)
                    super().do_GET()
                def log_message(self, *_args):
                    pass

            with http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler) as server:
                thread = threading.Thread(target=server.serve_forever, daemon=True)
                thread.start()
                try:
                    base = f"http://127.0.0.1:{server.server_port}"
                    play(lib, base + "/clear.m3u8")
                    assert "/clear.ts" in requested, "clear segment not requested"
                    print("PASS: clear HLS decoded and played")
                    play(lib, base + "/aes.m3u8")
                    assert "/key.bin" in requested and "/encrypted.ts" in requested, "AES fixture not requested"
                    print("PASS: AES-128 HLS decoded and played with test-only key")
                finally:
                    server.shutdown()
                    thread.join(timeout=5)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("dll", type=Path)
    args = parser.parse_args()
    run(args.dll.resolve(strict=True))
