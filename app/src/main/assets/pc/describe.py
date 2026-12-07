#!/usr/bin/env python3
"""
AI Sticker Search: describe your stickers on a PC, then import the results on the phone.

Extract the export zip ("Extract All"), then in that folder either double-click
"Start on Windows.bat", or run:

    python describe.py          (python3 on Mac/Linux, or "py describe.py" on some Windows PCs)

It runs a vision model on this computer (Ollama) over every sticker in the folder, using the same
prompt as the phone, and writes results.jsonl into the same folder. The first time it helps you
pick a model and, after asking, downloads Ollama and the model into "AI model" in this folder
(an Ollama you already have is used instead).

Pause any time by pressing Enter (or Ctrl+C): the stickers in progress are finished and saved
first. You can then import results.jsonl on the phone, and later start it again to carry on where
it stopped. While it's running, results-snapshot.jsonl is a complete copy you can take any time.

Only the Python standard library is needed (Python 3.9+). Your stickers stay on this computer:
the script talks only to a model server on this machine or your home network, and refuses
anything else unless you pass --allow-remote.
"""
import argparse
import atexit
import base64
import collections
import hashlib
import ipaddress
import json
import os
import platform
import shutil
import signal
import socket
import subprocess
import sys
import tarfile
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile
from concurrent.futures import FIRST_COMPLETED, ThreadPoolExecutor, wait

DEFAULT_MODEL = "gemma3:12b"


def is_local(url: str) -> bool:
    host = urllib.parse.urlparse(url).hostname or ""
    if host in ("localhost", "") or host.endswith(".local"):
        return True
    try:
        for info in socket.getaddrinfo(host, None):
            ip = ipaddress.ip_address(info[4][0])
            if not (ip.is_loopback or ip.is_private or ip.is_link_local):
                return False
        return True
    except (socket.gaierror, ValueError):
        return False


def post(url: str, body: dict, timeout: float, headers=None) -> dict:
    req = urllib.request.Request(
        url, data=json.dumps(body).encode("utf-8"),
        headers={"Content-Type": "application/json", **(headers or {})},
    )
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.loads(r.read().decode("utf-8"))


def ask_ollama(args, prompt: str, image_b64: str) -> str:
    body = {
        "model": args.model, "prompt": prompt, "images": [image_b64], "stream": False,
        "format": "json", "keep_alive": "30m",
        "options": {"temperature": 0.2, "top_k": 20, "num_predict": 1500, "num_ctx": 4096},
    }
    return post(args.url.rstrip("/") + "/api/generate", body, args.timeout)["response"]


def ask_openai(args, prompt: str, image_b64: str) -> str:
    body = {
        "model": args.model, "temperature": 0.2, "max_tokens": 1500,
        "messages": [{"role": "user", "content": [
            {"type": "text", "text": prompt},
            {"type": "image_url", "image_url": {"url": "data:image/jpeg;base64," + image_b64}},
        ]}],
    }
    key = os.environ.get("OPENAI_API_KEY")
    headers = {"Authorization": "Bearer " + key} if key else None
    reply = post(args.url.rstrip("/") + "/chat/completions", body, args.timeout, headers)
    return reply["choices"][0]["message"]["content"]


PC_PROMPT_VERSION = 2

CHECKLIST = """First notice everything that could matter:
- Who or what: person, animal, cartoon or object. Name well-known cartoon, anime or meme characters only if you are sure; never guess the names of real people.
- Face and body: expression, eyes, gestures, posture, what the hands are doing.
- Clothing and accessories, and what they suggest: a tie, suit or ID badge suggests office, work or a formal occasion; a uniform suggests that job or school; a helmet suggests riding or cycling; a party hat suggests a birthday; pyjamas suggest bedtime or a lazy day.
- Objects and props, and the activity they suggest: laptop, phone, coffee, money, food, books, steering wheel, gym weights, gifts.
- Setting and background: office, classroom, home, bed, kitchen, road, gym, beach, stage, hospital, rain; also time of day, weather, season, and festivals or occasions (Diwali, Holi, Eid, Christmas, a wedding, a cricket match).
- Text, emoji and symbols in the picture: copy text exactly; note its language and script.
- Motion and story, for animated stickers: what changes from frame to frame.
- References: a famous meme format, film or TV scene, or Bollywood dialogue, if you recognise it.

Then work out when someone would send it: what they mean, to whom (friend, family, colleague, partner), and in what situation (morning greeting, Monday at work, exam stress, payday, traffic, a late reply). Only state what is visible or strongly implied; don't invent details."""


def _vocab_from_old_prompt(prompt: str, key: str) -> list:
    """Exports made before the manifest listed the vocabularies: read them out of the old prompt text."""
    marker = f'"{key}": 1-4 of ['
    i = prompt.find(marker)
    if i < 0:
        return []
    j = prompt.find("]", i)
    return [w.strip() for w in prompt[i + len(marker):j].split(",") if w.strip()]


def build_prompt(item: dict, manifest: dict, style: str) -> str:
    """The prompt for one sticker. "pc" (default) asks a bigger model to look closely first."""
    if style == "app":
        return item["prompt"]
    emotions = manifest.get("emotions_vocab") or _vocab_from_old_prompt(item.get("prompt", ""), "emotions")
    intents = manifest.get("intents_vocab") or _vocab_from_old_prompt(item.get("prompt", ""), "intents")
    animated = bool(item.get("animated"))
    lines = ["You are labelling a WhatsApp sticker so someone can find it later by typing what they want to say in a chat. "
             "Study the picture closely before answering."]
    if animated:
        secs = item.get("duration_ms")
        lasting = f", lasting about {secs / 1000:.1f} seconds" if secs else ""
        lines.append("The picture shows 4 frames of an animated sticker in time order (left to right, then top to bottom)"
                     f"{lasting}. Describe what happens across the frames and what it expresses, not just the character.")
    lines.append("")
    lines.append(CHECKLIST)
    lines.append("")
    emo = f"1-4 of [{', '.join(emotions)}]" if emotions else "1-4 single words"
    inte = f"1-4 of [{', '.join(intents)}]" if intents else "1-4 short snake_case labels such as responding_to_joke"
    lines.append("Reply with one JSON object and nothing else, with these keys in this order:")
    lines.append('"observations": 5-12 short notes of the concrete details you noticed,')
    lines.append('"description": one or two sentences: who or what is shown, the setting or context it implies, and what it expresses '
                 '(e.g. "Cartoon office worker in a shirt and tie slumped over a laptop, exhausted by a long workday"),')
    lines.append('"text": any words written in the sticker, exactly, or "",')
    lines.append('"visible": 3-10 concrete things visible (objects, clothing, props, setting) as short English words,')
    lines.append('"setting": 1-5 situations or contexts it implies (e.g. "office", "work meeting", "birthday", "road trip"),')
    lines.append(f'"emotions": {emo},')
    lines.append(f'"intents": {inte},')
    lines.append('"tags": 8-16 short English search words covering who, what, mood, setting and situation,')
    lines.append('"phrases": 5-8 short things someone might type to find it, in English,')
    lines.append('"hinglish": 3-5 such phrases in romanized Hindi (e.g. "kya bakwas hai", "office ka scene"),')
    lines.append('"hindi": 1-3 such phrases in Devanagari,')
    lines.append('"emoji": one emoji that fits,')
    lines.append('"confidence": a number from 0 to 1 for how sure you are of the meaning.')
    return "\n".join(lines)


def readable(raw: str) -> bool:
    start, end = raw.find("{"), raw.rfind("}")
    if start < 0 or end <= start:
        return False
    try:
        return bool(json.loads(raw[start:end + 1]).get("description"))
    except (ValueError, AttributeError):
        return False


MODELS = [
    ("gemma3:12b", "best descriptions; needs a graphics card with about 10 GB of memory, or a Mac with 16 GB "
                   "(8.1 GB download)"),
    ("gemma3:4b", "faster and smaller; for laptops and modest PCs (3.3 GB download)"),
]


def ollama_models(url: str) -> list:
    """Names of the models Ollama has, or exits with setup help if Ollama isn't running."""
    try:
        with urllib.request.urlopen(url.rstrip("/") + "/api/tags", timeout=10) as r:
            return [m.get("name", "") for m in json.loads(r.read()).get("models", [])]
    except (urllib.error.URLError, OSError):
        sys.exit(f"Nothing answers at {url}. Start that model server (for Ollama: open it), and start this again.\n"
                 "Or start this without --url: it then offers to set up Ollama in this folder.")


def has_model(names: list, model: str) -> bool:
    return (model if ":" in model else model + ":latest") in names


def pull_model(url: str, model: str) -> None:
    """Downloads a model through Ollama (only the model comes in; no sticker goes out)."""
    print(f"Downloading {model} through Ollama. This happens once and can take a while...")
    req = urllib.request.Request(url.rstrip("/") + "/api/pull", data=json.dumps({"model": model, "stream": True}).encode(),
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=3600) as r:
        for raw in r:
            try:
                msg = json.loads(raw)
            except ValueError:
                continue
            if msg.get("error"):
                sys.exit(f"Ollama couldn't download {model}: {msg['error']}")
            total, done = msg.get("total"), msg.get("completed")
            if total and done:
                print(f"\r  {msg.get('status', '')[:30]:30} {done / total * 100:5.1f}%   ", end="", flush=True)
    print(f"\r  {model} is ready.{' ' * 40}")


def choose_model(url: str, names: list, interactive: bool, force: bool = False) -> str:
    """First run (or --choose-model): offer the models, download the chosen one."""
    ready = [m for m, _ in MODELS if has_model(names, m)]
    if ready and not force:
        return ready[0]
    if force and not interactive:
        sys.exit("--choose-model needs a keyboard: run it in a terminal window, or pass --model gemma3:4b instead.")
    if not interactive:
        sys.exit(f"Ollama has no vision model for this yet. Run:  ollama pull {MODELS[0][0]}   (or {MODELS[1][0]} on a smaller PC)")
    model = pick_model()
    if not has_model(names, model):
        pull_model(url, model)
    return model


def pick_model() -> str:
    """Asks which model to use (the first-run menu)."""
    print("Which model should describe your stickers?")
    for i, (m, why) in enumerate(MODELS, 1):
        print(f"  {i}) {m}: {why}")
    while True:
        pick = input("Type 1 or 2 (or a model name) and press Enter [1]: ").strip() or "1"
        if pick.isdigit() and 1 <= int(pick) <= len(MODELS):
            return MODELS[int(pick) - 1][0]
        if pick and not pick.isdigit():
            return pick


# ---------------- One-click setup: Ollama and the model, in this folder ----------------
#
# If Ollama isn't already on this computer with a model, this offers to download Ollama (the
# program that runs the AI) and the model into "AI model" next to this script, and runs its own
# private copy of Ollama from there. Nothing is installed anywhere else: deleting the folder removes
# it all. It always asks first, with the sizes.

AI_DIR = "AI model"
PRIVATE_PORT = 11435  # not Ollama's usual 11434, so it never clashes with an Ollama that's installed
OLLAMA_DOWNLOADS = os.environ.get("STICKER_SEARCH_OLLAMA_BASE", "https://github.com/ollama/ollama/releases/latest/download")
OLLAMA_SIZE_GB = {"ollama-windows-amd64.zip": 1.8, "ollama-windows-arm64.zip": 0.5, "ollama-darwin.tgz": 0.2,
                  "ollama-linux-amd64.tar.zst": 1.7, "ollama-linux-arm64.tar.zst": 1.8}
MODEL_SIZE_GB = {"gemma3:12b": 8.1, "gemma3:4b": 3.3}
REMEMBER = os.path.join(os.path.expanduser("~"), ".ai-sticker-search-pc.json")
PRIVATE = None  # the private Ollama this run started, if any


def ollama_asset(system: str = "", machine: str = "") -> str:
    """The Ollama download for this computer, or "" if there isn't one."""
    system = (system or platform.system()).lower()
    # Windows reports the real processor here even when Python itself runs emulated.
    machine = (machine or os.environ.get("PROCESSOR_ARCHITEW6432") or os.environ.get("PROCESSOR_ARCHITECTURE")
               or platform.machine()).lower()
    arm = machine in ("arm64", "aarch64", "arm64e", "armv8l", "armv8")
    if system == "windows":
        return "ollama-windows-arm64.zip" if arm else "ollama-windows-amd64.zip"
    if system == "darwin":
        return "ollama-darwin.tgz"
    if system == "linux":
        return f"ollama-linux-{'arm64' if arm else 'amd64'}.tar.zst"
    return ""


def parse_sha256sums(text: str) -> dict:
    """sha256sum.txt lines ("<hash>  ./<file>") as {file: hash}."""
    sums = {}
    for line in text.splitlines():
        parts = line.split()
        if len(parts) >= 2 and len(parts[0]) == 64:
            sums[parts[-1].lstrip("*").replace("./", "", 1)] = parts[0].lower()
    return sums


def gb(n_bytes: float) -> str:
    return f"{n_bytes / 1e9:.1f} GB"


def _fetch(url: str, timeout: float = 60):
    return urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "AI-Sticker-Search-PC"}), timeout=timeout)


def download(url: str, dest: str, label: str, tries: int = 6) -> None:
    """Downloads url to dest with progress. A cut-off download carries on where it stopped (dest.part)."""
    part = dest + ".part"
    for attempt in range(1, tries + 1):
        have = os.path.getsize(part) if os.path.exists(part) else 0
        headers = {"User-Agent": "AI-Sticker-Search-PC"}
        if have:
            headers["Range"] = f"bytes={have}-"
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=60) as r:
                if have and r.status != 206:
                    have = 0  # the server sent the whole file again
                total = have + int(r.headers.get("Content-Length") or 0)
                done, shown = have, 0.0
                with open(part, "ab" if have else "wb") as f:
                    while True:
                        chunk = r.read(1 << 20)
                        if not chunk:
                            break
                        f.write(chunk)
                        done += len(chunk)
                        if time.time() - shown > 0.5:
                            shown = time.time()
                            pct = f" {done / total * 100:5.1f}%" if total else ""
                            print(f"\r  {label}: {done / 1e6:,.0f} of {total / 1e6:,.0f} MB{pct}   " if total
                                  else f"\r  {label}: {done / 1e6:,.0f} MB   ", end="", flush=True)
                if total and done < total:
                    raise OSError("the download stopped early")
            os.replace(part, dest)
            print(f"\r  {label}: done ({done / 1e6:,.0f} MB).{' ' * 30}", flush=True)
            return
        except urllib.error.HTTPError as e:
            if e.code == 416 and have:  # asked for bytes past the end: the .part file is already complete
                os.replace(part, dest)
                return
            if attempt == tries or e.code in (403, 404):
                sys.exit(f"\nCouldn't download {label} ({e.code} {e.reason}). Check the internet connection and start again.")
        except (urllib.error.URLError, OSError) as e:
            if attempt == tries:
                sys.exit(f"\nCouldn't download {label}: {e}. Start again to carry on where it stopped.")
        print(f"\n  The connection dropped; trying again ({attempt}/{tries - 1})...", flush=True)
        time.sleep(min(30, 3 * attempt))


def sha256_of(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            h.update(block)
    return h.hexdigest()


def _inside(root: str, name: str) -> bool:
    root = os.path.realpath(root)
    return os.path.realpath(os.path.join(root, name)).startswith(root + os.sep)


def extract(archive: str, dest: str) -> None:
    """Unpacks Ollama's .zip, .tgz or .tar.zst into dest, refusing anything that points outside it."""
    os.makedirs(dest, exist_ok=True)
    if archive.endswith(".zip"):
        with zipfile.ZipFile(archive) as z:
            if not all(_inside(dest, n) for n in z.namelist()):
                sys.exit("The Ollama download has unexpected paths in it; stopped to be safe.")
            z.extractall(dest)
        return
    if archive.endswith(".tgz") or archive.endswith(".tar.gz"):
        with tarfile.open(archive, "r:gz") as t:
            _safe_extract(t, dest)
        return
    # .tar.zst (Linux): Python 3.14 reads zstd itself; otherwise use the system's tar or zstd.
    try:
        from compression import zstd  # type: ignore[import-not-found]
        with zstd.open(archive) as zf, tarfile.open(fileobj=zf, mode="r|") as t:
            _safe_extract(t, dest)
        return
    except ImportError:
        pass
    if shutil.which("zstd"):
        with subprocess.Popen(["zstd", "-dc", archive], stdout=subprocess.PIPE) as zp:
            with tarfile.open(fileobj=zp.stdout, mode="r|") as t:
                _safe_extract(t, dest)
        if zp.returncode == 0:
            return
    sys.exit(ZSTD_HELP)


ZSTD_HELP = ("Unpacking Ollama on Linux needs the small 'zstd' tool, which isn't installed. Install it, then start this again:\n"
             "  Ubuntu/Debian: sudo apt install zstd     Fedora: sudo dnf install zstd     Arch: sudo pacman -S zstd")


def can_unzstd() -> bool:
    try:
        from compression import zstd  # type: ignore[import-not-found]  # noqa: F401  (Python 3.14+)
        return True
    except ImportError:
        return bool(shutil.which("zstd"))


def _safe_extract(t: tarfile.TarFile, dest: str) -> None:
    if hasattr(tarfile, "data_filter"):
        t.extractall(dest, filter="data")
        return
    for m in t:  # older Python: check each entry by hand
        if not _inside(dest, m.name) or (m.issym() or m.islnk()) and not _inside(dest, os.path.join(os.path.dirname(m.name), m.linkname)):
            sys.exit("The Ollama download has unexpected paths in it; stopped to be safe.")
        t.extract(m, dest)


def find_ollama_binary(folder: str) -> str:
    """The ollama program inside an unpacked download (Windows: ollama.exe; Linux: bin/ollama)."""
    for rel in ("ollama.exe", "ollama", os.path.join("bin", "ollama")):
        p = os.path.join(folder, rel)
        if os.path.isfile(p):
            return p
    return ""


def system_ollama_binary() -> str:
    """An Ollama already installed on this computer, if any (it's then used instead of downloading one)."""
    found = shutil.which("ollama")
    if found:
        return found
    for p in ("/Applications/Ollama.app/Contents/Resources/ollama",
              os.path.join(os.environ.get("LOCALAPPDATA", ""), "Programs", "Ollama", "ollama.exe")):
        if p and os.path.isfile(p):
            return p
    return ""


def folder_has_model(ai_dir: str, model: str) -> bool:
    """Whether the model is already downloaded into this AI model folder (no server needed to tell)."""
    name, _, tag = model.partition(":")
    return os.path.isfile(os.path.join(ai_dir, "models", "manifests", "registry.ollama.ai", "library", name, tag or "latest"))


def server_models(url: str):
    """Model names of an Ollama answering at url, or None if nothing answers there."""
    try:
        with urllib.request.urlopen(url.rstrip("/") + "/api/tags", timeout=3) as r:
            return [m.get("name", "") for m in json.loads(r.read()).get("models", [])]
    except (urllib.error.URLError, OSError, ValueError):
        return None


class PrivateOllama:
    """This folder's own Ollama, on its own port, with its models kept in the folder. Stopped on exit."""

    def __init__(self, binary: str, ai_dir: str):
        self.binary, self.ai_dir = binary, ai_dir
        self.url = f"http://127.0.0.1:{PRIVATE_PORT}"
        self.proc = None
        self.restarts = 0
        self._job = None

    def start(self) -> None:
        if server_models(self.url) is not None:
            return  # one left running by an earlier run (e.g. its window was closed): use it
        home = os.path.join(self.ai_dir, "home")  # Ollama keeps a key and a cache in "home": keep them in the folder too
        os.makedirs(home, exist_ok=True)
        env = dict(os.environ, OLLAMA_HOST=f"127.0.0.1:{PRIVATE_PORT}",
                   OLLAMA_MODELS=os.path.join(self.ai_dir, "models"), HOME=home, USERPROFILE=home)
        log = open(os.path.join(self.ai_dir, "ollama.log"), "ab")
        kwargs = {"stdin": subprocess.DEVNULL, "stdout": log, "stderr": subprocess.STDOUT, "env": env}
        if os.name == "nt":
            # No window of its own, and Ctrl+C here (pause) doesn't reach it.
            kwargs["creationflags"] = 0x08000000 | 0x00000200  # CREATE_NO_WINDOW | CREATE_NEW_PROCESS_GROUP
        else:
            kwargs["start_new_session"] = True  # Ctrl+C pauses this script; it doesn't stop the model
        self.proc = subprocess.Popen([self.binary, "serve"], **kwargs)
        log.close()
        self._tie_to_this_window()
        for _ in range(120):
            if server_models(self.url) is not None:
                return
            if self.proc.poll() is not None:
                break
            time.sleep(0.5)
        tail = ""
        try:
            with open(os.path.join(self.ai_dir, "ollama.log"), encoding="utf-8", errors="replace") as f:
                tail = "".join(f.readlines()[-8:])
        except OSError:
            pass
        sys.exit(f"Ollama (in {self.ai_dir}) didn't start. The last lines of its log, ollama.log:\n{tail}")

    def _tie_to_this_window(self) -> None:
        """Windows: if this window is closed, Windows stops this Ollama too (a job object)."""
        if os.name != "nt" or self.proc is None:
            return
        try:
            import ctypes
            from ctypes import wintypes
            k32 = ctypes.WinDLL("kernel32", use_last_error=True)
            k32.CreateJobObjectW.restype = wintypes.HANDLE
            k32.OpenProcess.restype = wintypes.HANDLE
            k32.SetInformationJobObject.argtypes = [wintypes.HANDLE, ctypes.c_int, ctypes.c_void_p, wintypes.DWORD]
            k32.AssignProcessToJobObject.argtypes = [wintypes.HANDLE, wintypes.HANDLE]
            k32.CloseHandle.argtypes = [wintypes.HANDLE]
            job = k32.CreateJobObjectW(None, None)

            class Limits(ctypes.Structure):
                _fields_ = [("PerProcessUserTimeLimit", ctypes.c_int64), ("PerJobUserTimeLimit", ctypes.c_int64),
                            ("LimitFlags", wintypes.DWORD), ("MinimumWorkingSetSize", ctypes.c_size_t),
                            ("MaximumWorkingSetSize", ctypes.c_size_t), ("ActiveProcessLimit", wintypes.DWORD),
                            ("Affinity", ctypes.c_size_t), ("PriorityClass", wintypes.DWORD),
                            ("SchedulingClass", wintypes.DWORD)]

            class Extended(ctypes.Structure):
                _fields_ = [("Basic", Limits), ("Io", ctypes.c_uint64 * 6), ("ProcessMemoryLimit", ctypes.c_size_t),
                            ("JobMemoryLimit", ctypes.c_size_t), ("PeakProcessMemoryUsed", ctypes.c_size_t),
                            ("PeakJobMemoryUsed", ctypes.c_size_t)]

            info = Extended()
            info.Basic.LimitFlags = 0x2000  # JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE
            k32.SetInformationJobObject(job, 9, ctypes.byref(info), ctypes.sizeof(info))  # 9: extended limits
            handle = k32.OpenProcess(0x0001 | 0x0100, False, self.proc.pid)  # PROCESS_TERMINATE | PROCESS_SET_QUOTA
            if handle and k32.AssignProcessToJobObject(job, handle):
                self._job = job  # kept open for as long as this script runs
            if handle:
                k32.CloseHandle(handle)
        except Exception:
            pass  # best effort: stop() still ends it on a normal exit

    def alive(self) -> bool:
        return self.proc is None or self.proc.poll() is None

    def restart(self) -> bool:
        """After a crash (often out of memory): start it again, at most 3 times."""
        if self.alive() or self.restarts >= 3:
            return False
        self.restarts += 1
        self._stop_group()  # a model runner the crashed server left behind would keep holding memory
        self.proc = None
        try:
            self.start()
            return True
        except SystemExit:
            return False

    def stop(self) -> None:
        if self.proc is not None and self.proc.poll() is None:
            self.proc.terminate()
            try:
                self.proc.wait(10)
            except subprocess.TimeoutExpired:
                self.proc.kill()
        self._stop_group()

    def _stop_group(self) -> None:
        """Mac/Linux: also end the model runner (llama-server) the server started, even if the server died.
        It shares the server's own process group. (On Windows the job object does this.)"""
        if os.name == "nt" or self.proc is None or not hasattr(os, "killpg"):
            return
        for sig, wait_s in ((signal.SIGTERM, 5), (signal.SIGKILL, 0)):
            try:
                os.killpg(self.proc.pid, sig)
            except (ProcessLookupError, PermissionError, OSError):
                return  # nothing left in the group
            deadline = time.time() + wait_s
            while time.time() < deadline:
                try:
                    os.killpg(self.proc.pid, 0)
                except (ProcessLookupError, OSError):
                    return
                time.sleep(0.2)


def _remembered_ai_dir() -> str:
    try:
        with open(REMEMBER, encoding="utf-8") as f:
            return json.load(f).get("ai_dir", "")
    except (OSError, ValueError, AttributeError):
        return ""


def _remember_ai_dir(ai_dir: str) -> None:
    try:
        with open(REMEMBER, "w", encoding="utf-8") as f:
            json.dump({"ai_dir": ai_dir}, f)
    except OSError:
        pass


MANUAL_STEPS = ("To set it up yourself instead: install Ollama from https://ollama.com, open it, and start this again.\n"
                "It then downloads only the model, into Ollama's own folder.")


def sizes_needed(asset: str, ai_dir: str) -> bool:
    return bool(asset) and not os.path.exists(os.path.join(ai_dir, asset))


def prepare_ollama(export_folder: str, args, settings: dict, interactive: bool) -> str:
    """
    Makes sure a model server with a model is ready, and returns its address.
    An Ollama already running with a usable model is used as it is. Otherwise, after asking, Ollama
    and the model are downloaded into "AI model" here, and a private Ollama is started from there.
    """
    global PRIVATE
    usual = "http://localhost:11434"
    wanted = args.model or (None if args.choose_model else settings.get("model"))
    names = server_models(usual)
    if names is not None and not args.choose_model:
        if (wanted and has_model(names, wanted)) or (not wanted and any(has_model(names, m) for m, _ in MODELS)):
            return usual

    ai_dir = os.path.join(export_folder, AI_DIR)
    earlier = _remembered_ai_dir()
    here_ready = bool(find_ollama_binary(os.path.join(ai_dir, "ollama"))) or any(folder_has_model(ai_dir, m) for m, _ in MODELS)
    if (not here_ready and earlier and os.path.normcase(os.path.abspath(earlier)) != os.path.normcase(os.path.abspath(ai_dir))
            and any(folder_has_model(earlier, m) for m, _ in MODELS)):
        if not interactive or _yes_no(f"Use the AI model you downloaded before, in {earlier}?", True):
            ai_dir = earlier

    binary = find_ollama_binary(os.path.join(ai_dir, "ollama")) or system_ollama_binary()
    if not wanted:
        have = [m for m, _ in MODELS if folder_has_model(ai_dir, m)]
        if have and not args.choose_model:
            wanted = have[0]
        elif not interactive:
            sys.exit("No AI model is set up on this computer yet. Double-click the starter in this folder "
                     "(it asks before downloading anything), or:\n" + MANUAL_STEPS)
        else:
            wanted = pick_model()
    if names is not None and has_model(names, wanted):
        args.model, args.choose_model = wanted, False  # the Ollama already here has it: nothing to download
        return usual
    model_needed = not folder_has_model(ai_dir, wanted)
    asset = "" if binary else ollama_asset()
    if not binary and not asset:
        sys.exit(f"There's no Ollama download for this computer ({platform.system()} {platform.machine()}).\n" + MANUAL_STEPS)
    if asset.endswith(".zst") and not can_unzstd():
        sys.exit(ZSTD_HELP)  # say so before a 1.7 GB download, not after

    if sizes_needed(asset, ai_dir) or model_needed:
        if not interactive:
            sys.exit(f"{wanted} isn't downloaded yet. Double-click the starter in this folder (it asks first), or:\n"
                     + MANUAL_STEPS)
        sizes = []
        if asset and not os.path.exists(os.path.join(ai_dir, asset)):  # a finished earlier download isn't fetched again
            sizes.append(("Ollama, the program that runs the AI", OLLAMA_SIZE_GB.get(asset, 1.8)))
        if model_needed:
            sizes.append((f"the {wanted} model", MODEL_SIZE_GB.get(wanted, 5.0)))
        need = sum(s for _, s in sizes)
        os.makedirs(ai_dir, exist_ok=True)
        free = shutil.disk_usage(ai_dir).free / 1e9
        print("\nTo describe stickers on this computer, it needs to download:")
        for what, size in sizes:
            print(f"  - {what:40} about {size:.1f} GB")
        print(f"It all goes in this folder:  {ai_dir}")
        print("Nothing is installed anywhere else: delete that folder to remove it. Your stickers aren't uploaded;\n"
              f"only these downloads come in. Free space there: {free:,.0f} GB.")
        if free < need + 2:
            sys.exit(f"There isn't enough free space: about {need + 2:.0f} GB is needed. Free some space, or move this "
                     "folder to a drive with more room, and start again.")
        if not _yes_no("Download now?", True):
            sys.exit("Nothing was downloaded.\n" + MANUAL_STEPS)

    if asset:
        odir = os.path.join(ai_dir, "ollama")
        archive = os.path.join(ai_dir, asset)
        if not os.path.exists(archive):
            download(f"{OLLAMA_DOWNLOADS}/{asset}", archive, "Ollama")
        print("  Checking the download...", flush=True)
        try:
            with _fetch(f"{OLLAMA_DOWNLOADS}/sha256sum.txt") as r:
                expected = parse_sha256sums(r.read().decode("utf-8", "replace")).get(asset)
        except (urllib.error.URLError, OSError):
            expected = None
        if not expected:
            sys.exit("Couldn't get Ollama's checksums to check the download. Check the internet connection and start again.")
        if sha256_of(archive) != expected:
            os.remove(archive)  # damaged, or a newer Ollama came out meanwhile: the next start downloads it again
            sys.exit("The Ollama download didn't check out (it may have been damaged on the way). Start again to download it again.")
        print("  Unpacking Ollama...", flush=True)
        extract(archive, odir)
        os.remove(archive)
        binary = find_ollama_binary(odir)
        if not binary:
            sys.exit(f"Couldn't find the ollama program in {odir}.")
        if os.name != "nt":
            os.chmod(binary, os.stat(binary).st_mode | 0o111)

    PRIVATE = PrivateOllama(binary, ai_dir)
    atexit.register(PRIVATE.stop)
    if hasattr(signal, "SIGHUP"):
        signal.signal(signal.SIGHUP, lambda *_: (PRIVATE.stop(), os._exit(129)))  # terminal window closed
    print(f"Starting Ollama from {ai_dir}...", flush=True)
    PRIVATE.start()
    if model_needed:
        pull_model(PRIVATE.url, wanted)
    _remember_ai_dir(ai_dir)
    args.model = wanted
    args.choose_model = False
    return PRIVATE.url


class Export:
    """The extracted export folder (normal case), or the zip itself (older instructions)."""

    def __init__(self, path: str):
        if os.path.isdir(path) and not os.path.exists(os.path.join(path, "manifest.json")):
            # Started next to the zip instead of inside the extracted folder: use the zip if there's one.
            zips = [f for f in os.listdir(path) if f.lower().endswith(".zip") and f.lower().startswith("sticker-search-export")]
            if len(zips) == 1:
                path = os.path.join(path, zips[0])
        self._zip = None
        self._lock = threading.Lock()
        if os.path.isdir(path):
            manifest_path = os.path.join(path, "manifest.json")
            if not os.path.exists(manifest_path):
                sys.exit("There's no manifest.json here. Right-click the export zip, choose Extract All, "
                         "and start describe.py from inside the extracted folder.")
            self.folder = os.path.abspath(path)
            with open(manifest_path, encoding="utf-8") as f:
                self.manifest = json.load(f)
        else:
            self._zip = zipfile.ZipFile(path)
            self.folder = os.path.dirname(os.path.abspath(path))
            self.manifest = json.loads(self._zip.read("manifest.json"))

    def image(self, name: str) -> bytes:
        if self._zip is not None:
            with self._lock:
                return self._zip.read(name)
        with open(os.path.join(self.folder, *name.split("/")), "rb") as f:
            return f.read()


def _yes_no(question: str, default: bool) -> bool:
    hint = "[Y/n]" if default else "[y/N]"
    while True:
        a = input(f"{question} {hint} ").strip().lower()
        if not a:
            return default
        if a in ("y", "yes"):
            return True
        if a in ("n", "no"):
            return False


def choose_items(items: list, args, settings: dict, interactive: bool) -> list:
    """
    The export marks who described each sticker (described_by: none yet, "phone", "pc", "shared").
    New ones are always done; whether to redo the phone's (and earlier PC/shared) ones is asked once
    and remembered in settings.json. New ones come first, so a pause leaves the gaps filled.
    """
    new = [it for it in items if not it.get("described_by")]
    phone = [it for it in items if it.get("described_by") == "phone"]
    other = [it for it in items if it.get("described_by") in ("pc", "shared")]
    if not phone and not other:
        return new  # older exports, or nothing described yet: nothing to ask
    print(f"{len(items):,} stickers in this export: {len(new):,} not described yet, {len(phone):,} described by your "
          f"phone's AI, {len(other):,} described on a PC or another phone before.")

    def decide(key: str, flag, count: int, question: str, default: bool) -> bool:
        if flag is not None:
            settings[key] = flag
        elif key not in settings:
            if interactive:
                settings[key] = _yes_no(question, default)
            else:
                settings[key] = default
                what = "described by your phone's AI" if key == "redo_phone" else "described on a PC or another phone before"
                print(f"  ({'Including' if default else 'Skipping'} the {count:,} {what}; "
                      f"use --include-{key[5:]} or --skip-{key[5:]} to choose.)")
        return bool(settings[key])

    redo_phone = bool(phone) and decide(
        "redo_phone", args.phone_choice, len(phone),
        f"Also describe the {len(phone):,} your phone's AI described? A PC model usually does better, and its "
        "descriptions replace the phone's when you import.", True)
    redo_other = bool(other) and decide(
        "redo_other", args.other_choice, len(other),
        f"Redo the {len(other):,} described on a PC or another phone before?", False)
    return new + (phone if redo_phone else []) + (other if redo_other else [])


def load_settings(folder: str) -> dict:
    try:
        with open(os.path.join(folder, "settings.json"), encoding="utf-8") as f:
            return json.load(f)
    except (OSError, ValueError):
        return {}


def save_settings(folder: str, settings: dict) -> None:
    try:
        with open(os.path.join(folder, "settings.json"), "w", encoding="utf-8") as f:
            json.dump(settings, f, indent=2)
    except OSError:
        pass


def main(interactive: bool) -> None:
    global KEYS
    here = os.path.dirname(os.path.abspath(__file__))
    p = argparse.ArgumentParser(description="Describe AI Sticker Search stickers with a local vision model.")
    p.add_argument("export", nargs="?", default=here,
                   help="the extracted export folder (default: the folder this script is in), or the export zip")
    p.add_argument("--model", default=None, help=f"model name (default: the one chosen the first time; {MODELS[0][0]} or {MODELS[1][0]})")
    p.add_argument("--api", choices=["ollama", "openai"], default="ollama",
                   help="ollama (default), or any OpenAI-compatible local server such as LM Studio or llama.cpp")
    p.add_argument("--url", default=None, help="server address (default http://localhost:11434, or http://localhost:1234/v1 for --api openai)")
    p.add_argument("--workers", type=int, default=1, help="stickers in parallel (raise it if your server handles parallel requests)")
    p.add_argument("--limit", type=int, default=0, help="stop after this many stickers (to try it out)")
    p.add_argument("--choose-model", action="store_true", help="pick the model again (e.g. switch to the faster gemma3:4b)")
    p.add_argument("--include-phone", dest="phone_choice", action="store_const", const=True, default=None,
                   help="also describe the stickers your phone's AI described (replacing them on import)")
    p.add_argument("--skip-phone", dest="phone_choice", action="store_const", const=False, help="leave the phone's descriptions as they are")
    p.add_argument("--include-other", dest="other_choice", action="store_const", const=True, default=None,
                   help="also redo stickers described on a PC or another phone before")
    p.add_argument("--skip-other", dest="other_choice", action="store_const", const=False, help="leave those as they are")
    p.add_argument("--ask-again", action="store_true", help="forget the saved answers about which stickers to redo")
    p.add_argument("--prompt", choices=["pc", "app"], default="pc",
                   help="pc (default): a detailed look-first prompt for bigger models; app: the phone's shorter prompt")
    p.add_argument("--timeout", type=float, default=300, help="seconds to wait for one reply")
    p.add_argument("--out", default=None, help="results file (default results.jsonl in the export folder)")
    p.add_argument("--cleanup-when-done", action="store_true",
                   help="when every sticker is done, delete the Ollama and model downloaded into this folder (results stay)")
    p.add_argument("--shutdown-when-done", action="store_true",
                   help="when every sticker is done, shut down this computer (after a 60-second warning you can cancel)")
    p.add_argument("--allow-remote", action="store_true", help="allow a model server that isn't on this machine or your home network")
    args = p.parse_args()
    own_url = bool(args.url)
    args.url = args.url or ("http://localhost:11434" if args.api == "ollama" else "http://localhost:1234/v1")

    if not is_local(args.url) and not args.allow_remote:
        sys.exit(f"{args.url} isn't on this computer or your home network, so your stickers would leave it.\n"
                 "Pass --allow-remote if that's really what you want.")

    export = Export(args.export)
    manifest = export.manifest
    settings = load_settings(export.folder)
    if args.ask_again:
        settings.pop("redo_phone", None)
        settings.pop("redo_other", None)
    if args.api == "ollama" and not own_url:
        args.url = prepare_ollama(export.folder, args, settings, interactive)
    if args.api == "ollama":
        names = ollama_models(args.url)
        if args.model:
            if not has_model(names, args.model):
                if not interactive:
                    sys.exit(f"Ollama doesn't have {args.model} yet. Run:  ollama pull {args.model}")
                pull_model(args.url, args.model)
        elif args.choose_model:
            args.model = choose_model(args.url, names, interactive, force=True)
        elif settings.get("model") and has_model(names, settings["model"]):
            args.model = settings["model"]
        else:
            args.model = choose_model(args.url, names, interactive)
        if not args.model:
            sys.exit("No model chosen.")
    elif not args.model:
        sys.exit("With --api openai, also pass --model <the model name your server shows>.")
    settings["model"] = args.model
    save_settings(export.folder, settings)

    out_path = args.out or os.path.join(export.folder, "results.jsonl")
    snapshot_path = os.path.join(os.path.dirname(os.path.abspath(out_path)), "results-snapshot.jsonl")
    repair_tail(out_path)
    done = set()
    if os.path.exists(out_path):
        with open(out_path, encoding="utf-8") as f:
            for line in f:
                try:
                    done.add(json.loads(line)["sha256"])
                except (ValueError, KeyError):
                    pass
    selected = choose_items(manifest["items"], args, settings, interactive)
    save_settings(export.folder, settings)
    todo = [it for it in selected if it["sha256"] not in done]
    if args.limit:
        todo = todo[:args.limit]
    total = len(selected)
    earlier = sum(1 for it in selected if it["sha256"] in done)
    if not todo:
        print(f"All {total:,} chosen stickers are described. Copy results.jsonl from this folder to your phone and import it.")
        return
    pause_hint = "Press Enter to pause" if interactive else "Press Ctrl+C to pause"
    cleanup, shutdown = when_done_choices(args, interactive)
    if earlier:
        print(f"{earlier:,} already done from earlier runs; {len(todo):,} to go, with {args.model}. {pause_hint}.")
    else:
        print(f"{total:,} stickers to describe with {args.model}. {pause_hint} any time.")
    if cleanup or shutdown:
        plan = ", then ".join(x for x in ("delete the AI model" if cleanup else "", "shut down" if shutdown else "") if x)
        print(f"When every sticker is done: {plan}. (Not if you pause.)")

    ask = ask_ollama if args.api == "ollama" else ask_openai
    started = time.time()
    finished = failed = 0

    def describe(item):
        image = base64.b64encode(export.image(item["image"])).decode("ascii")
        t0 = time.time()
        raw = ""
        for _ in range(3):
            try:
                raw = ask(args, build_prompt(item, manifest, args.prompt), image)
            except urllib.error.HTTPError:
                raw = ""  # the server answered with an error for this sticker: try again, then skip it
            except (urllib.error.URLError, ConnectionError, TimeoutError, socket.timeout, OSError) as e:
                raise ServerDown(item, e)  # nobody answered: the server is gone, not the sticker
            if readable(raw):
                break
        return item, raw, time.time() - t0

    # Pausing: Enter (or the first Ctrl+C) finishes and saves the stickers in progress, then stops.
    # A second Ctrl+C quits at once.
    stop = threading.Event()

    def request_pause(how: str) -> None:
        if not stop.is_set():
            stop.set()
            print(f"\nPausing ({how}): finishing the stickers in progress and saving them...", flush=True)

    def on_ctrl_c(_sig, _frame):
        if stop.is_set():
            print("\nQuitting now. Everything saved so far stays in results.jsonl.", flush=True)
            os._exit(130)
        request_pause("Ctrl+C; press it again to quit at once")

    signal.signal(signal.SIGINT, on_ctrl_c)
    if interactive:
        # Started only now: the first-run model menu above reads the keyboard itself.
        KEYS = _Keys()
        KEYS.on_line = lambda: request_pause("Enter")

    workers = max(1, args.workers)
    pending = collections.deque(todo)
    in_flight = set()
    since_snapshot = 0
    down = False
    outages = 0
    tips_shown = set()
    wait_limit = float(os.environ.get("STICKER_SEARCH_SERVER_WAIT", "180"))

    def tip(key: str, text: str) -> None:
        if key not in tips_shown:
            tips_shown.add(key)
            print(f"\n  Tip: {text}", flush=True)

    def check_fit() -> None:
        """Ollama reports how much of the model sits in graphics memory; much less than all of it is slow."""
        if args.api != "ollama":
            return
        try:
            with urllib.request.urlopen(args.url.rstrip("/") + "/api/ps", timeout=10) as r:
                loaded = json.loads(r.read()).get("models", [])
        except (urllib.error.URLError, OSError, ValueError):
            return
        for m in loaded:
            if m.get("name") == args.model or m.get("model") == args.model:
                size, vram = m.get("size") or 0, m.get("size_vram") or 0
                if size and vram / size < 0.9:
                    smaller = " gemma3:4b fits better and is usually several times faster." if args.model != MODELS[1][0] else ""
                    tip("fit", f"only {vram / size:.0%} of {args.model} fits in your graphics memory, so it runs mostly on the "
                               f"processor (slow, and Ollama may run out of memory).{smaller} To switch, start again with --choose-model.")

    def server_up() -> bool:
        try:
            with urllib.request.urlopen(args.url.rstrip("/") + ("/api/tags" if args.api == "ollama" else "/models"), timeout=5):
                return True
        except (urllib.error.URLError, OSError):
            return False

    def wait_for_server() -> None:
        """Ollama stopped answering: wait for it to come back (or pause), instead of skipping every sticker."""
        nonlocal down
        since = time.time()
        while not stop.is_set():
            for _ in range(10):
                if stop.is_set():
                    return
                time.sleep(0.5)
            if PRIVATE is not None and not PRIVATE.alive():
                print("  Starting Ollama again...", flush=True)
                PRIVATE.restart()
            if server_up():
                down = False
                print("  Ollama is back; continuing.", flush=True)
                return
            if time.time() - since > wait_limit:
                waited = f"{wait_limit / 60:.0f} min" if wait_limit >= 60 else f"{wait_limit:.0f} s"
                request_pause(f"Ollama didn't come back within {waited}; "
                              + ("start this again" if PRIVATE is not None else "open Ollama, then start this again"))
                return

    with open(out_path, "a", encoding="utf-8") as out, ThreadPoolExecutor(max_workers=workers) as pool:
        def fill() -> None:
            # Only as many requests as workers are ever in flight, so pausing loses nothing.
            while len(in_flight) < workers and pending and not stop.is_set() and not down:
                in_flight.add(pool.submit(describe, pending.popleft()))

        fill()
        while True:
            if not in_flight:
                if down and not stop.is_set():
                    wait_for_server()
                    fill()
                    if in_flight:
                        continue
                break
            finished_now, _ = wait(in_flight, timeout=0.5, return_when=FIRST_COMPLETED)
            for fut in finished_now:
                in_flight.discard(fut)
                try:
                    item, raw, secs = fut.result()
                except ServerDown as e:
                    pending.appendleft(e.item)  # not this sticker's fault: it goes back in the queue
                    if not down:
                        down = True
                        outages += 1
                        more = (" It has stopped more than once: the model is probably too big for this PC's memory; "
                                "start again with --choose-model and pick gemma3:4b.") if outages > 1 else ""
                        reopen = ("It's being started again by itself." if PRIVATE is not None
                                  else "Open Ollama again if it's closed.")
                        print("\n  Ollama stopped responding (it may have run out of memory, or been closed). "
                              f"Waiting for it to come back. {reopen} {pause_hint} instead.{more}",
                              flush=True)
                    continue
                except Exception as e:  # anything else about one sticker shouldn't stop the run
                    failed += 1
                    print(f"\n  skipped one: {e}", file=sys.stderr)
                    continue
                if not readable(raw):
                    failed += 1
                    continue
                line = json.dumps({"sha256": item["sha256"], "model": args.model, "raw": raw,
                                   "prompt_version": manifest.get("prompt_version", 1),
                                   "pc_prompt": PC_PROMPT_VERSION if args.prompt == "pc" else 0,
                                   "seconds": round(secs, 1)}, ensure_ascii=False) + "\n"
                # One write per sticker, pushed to disk, so a copy taken now is at worst one line short.
                out.write(line)
                out.flush()
                os.fsync(out.fileno())
                finished += 1
                since_snapshot += 1
                if finished == 1:
                    check_fit()
                rate = (time.time() - started) / finished
                if finished == 5 and rate > 25 and args.model != MODELS[1][0]:
                    tip("slow", f"about {rate:.0f} s per sticker is slow. gemma3:4b is usually several times faster; "
                                "to switch, start again with --choose-model.")
                # rate is wall-clock time per sticker, so it already reflects parallel workers.
                left = (len(pending) + len(in_flight)) * rate
                if not stop.is_set() and not down:
                    print(f"\r  {finished + earlier:,}/{total:,} described · {rate:.1f} s each · about {left / 60:.0f} min left"
                          f" · {pause_hint}   ", end="", flush=True)
            fill()
            if since_snapshot >= 50:
                write_snapshot(out_path, snapshot_path)
                since_snapshot = 0
    write_snapshot(out_path, snapshot_path)

    described = finished + earlier
    if stop.is_set() and described < total:
        print(f"\nPaused: {described:,} of {total:,} described and saved in results.jsonl (in this folder).")
        print("You can import results.jsonl on the phone now (Settings › Faster: describe on a PC › Import results).")
        print("To continue later, start this again the same way; it picks up where it stopped.")
        return
    print(f"\nDone: {described:,} of {total:,} described"
          + (f", {failed} couldn't be read (start again to retry them)." if failed else "."))
    print("Copy results.jsonl from this folder to your phone, then in AI Sticker Search open "
          "Settings › Faster: describe on a PC › Import results.")
    if cleanup:
        delete_ai_model()
    if shutdown:
        shut_down_soon()


# ---------------- When it's done: clean up, shut down ----------------

SHUTTING_DOWN = False


def _size_of(path: str) -> int:
    total = 0
    for root, _dirs, files in os.walk(path):
        for f in files:
            try:
                total += os.lstat(os.path.join(root, f)).st_size
            except OSError:
                pass
    return total


def _model_parts(ai_dir: str) -> list:
    """What "delete the AI model" removes: exactly these, inside the AI model folder. Never Python or results."""
    parts = [os.path.join(ai_dir, n) for n in ("ollama", "models", "home", "ollama.log")]
    try:
        parts += [os.path.join(ai_dir, n) for n in os.listdir(ai_dir) if n.startswith("ollama-") and
                  (n.endswith(".part") or n.endswith(".zip") or n.endswith(".tgz") or n.endswith(".zst"))]
    except OSError:
        pass
    return [p for p in parts if os.path.exists(p)]


def when_done_choices(args, interactive: bool):
    """Asked once, before the long run (people walk away): clean up and/or shut down when it's all done."""
    cleanup, shutdown = args.cleanup_when_done, args.shutdown_when_done
    if cleanup and PRIVATE is None:
        print("(--cleanup-when-done only removes an AI model downloaded into this folder; "
              "this run uses an Ollama installed on the computer, so nothing will be deleted.)")
        cleanup = False
    if not interactive:
        return cleanup, shutdown
    if PRIVATE is not None and not cleanup:
        size = sum(_size_of(p) if os.path.isdir(p) else os.path.getsize(p) for p in _model_parts(PRIVATE.ai_dir))
        cleanup = _yes_no(f"When it's all done, delete Ollama and the model from \"{PRIVATE.ai_dir}\" to free about "
                          f"{size / 1e9:.1f} GB? Your results stay. (You'd download them again to describe more.)", False)
    if not shutdown:
        shutdown = _yes_no("When it's all done, shut down this computer? (You get 60 seconds to cancel.)", False)
    return cleanup, shutdown


def delete_ai_model() -> None:
    if PRIVATE is None:
        return
    PRIVATE.stop()
    ai_dir = PRIVATE.ai_dir
    freed = 0
    for p in _model_parts(ai_dir):
        try:
            if os.path.isdir(p) and not os.path.islink(p):
                size = _size_of(p)
                shutil.rmtree(p)
            else:
                size = os.path.getsize(p)
                os.remove(p)
            freed += size
        except OSError as e:
            print(f"  Couldn't delete {p}: {e}")
    if os.path.normcase(os.path.abspath(_remembered_ai_dir() or "")) == os.path.normcase(os.path.abspath(ai_dir)):
        try:
            os.remove(REMEMBER)
        except OSError:
            pass
    print(f"\nDeleted Ollama and the model: {freed / 1e9:.1f} GB freed. results.jsonl is still in this folder.")
    py = os.path.join(ai_dir, "python")
    if os.path.isdir(py):
        print(f"  The private Python ({_size_of(py) / 1e6:,.0f} MB) is still in {py}, because it's running "
              "this; delete the \"AI model\" folder after this window closes if you like.")


def shut_down_soon() -> None:
    """Shuts the computer down after a countdown that Enter or Ctrl+C cancels."""
    global SHUTTING_DOWN
    seconds = int(os.environ.get("STICKER_SEARCH_SHUTDOWN_SECONDS", "60"))
    cancel = threading.Event()
    if KEYS is not None:
        KEYS.on_line = cancel.set
    try:
        signal.signal(signal.SIGINT, lambda *_: cancel.set())
    except ValueError:
        pass
    how = "Press Enter or Ctrl+C" if KEYS is not None else "Press Ctrl+C"
    for left in range(seconds, 0, -1):
        print(f"\r  Shutting down this computer in {left:2d} s. {how} to cancel.   ", end="", flush=True)
        if cancel.wait(1):
            print("\n  Shutdown cancelled.")
            return
    print()
    system = platform.system()
    if system == "Windows":
        commands = [["shutdown", "/s", "/t", "0"]]
    elif system == "Darwin":
        commands = [["osascript", "-e", 'tell application "System Events" to shut down']]
    else:
        commands = [["systemctl", "poweroff"], ["loginctl", "poweroff"]]
    for cmd in commands:
        if os.environ.get("STICKER_SEARCH_SHUTDOWN_DRYRUN"):
            print("  (test) would run: " + " ".join(cmd))
            SHUTTING_DOWN = True
            return
        try:
            if subprocess.run(cmd, stdin=subprocess.DEVNULL, capture_output=True, timeout=60).returncode == 0:
                SHUTTING_DOWN = True
                print("  Shutting down.")
                return
        except (OSError, subprocess.TimeoutExpired):
            continue
    print("  This computer didn't allow shutting down from here; shut it down yourself when you like.")


class ServerDown(Exception):
    """The model server didn't answer at all (closed, crashed, out of memory): not this sticker's fault."""

    def __init__(self, item: dict, cause: Exception):
        super().__init__(str(cause))
        self.item = item


def repair_tail(path: str) -> None:
    """If a run was cut off mid-line, drop the half-written last line so new lines don't join onto it."""
    if not os.path.exists(path) or os.path.getsize(path) == 0:
        return
    with open(path, "rb+") as f:
        f.seek(-1, os.SEEK_END)
        if f.read(1) == b"\n":
            return
        f.seek(0)
        data = f.read()
        f.seek(data.rfind(b"\n") + 1)
        f.truncate()


def write_snapshot(src: str, dest: str) -> None:
    """A complete copy of the results so far, safe to copy to the phone even while the script runs."""
    if not os.path.exists(src):
        return
    tmp = dest + ".tmp"
    with open(src, "rb") as f:
        data = f.read()
    data = data[:data.rfind(b"\n") + 1]
    with open(tmp, "wb") as f:
        f.write(data)
        f.flush()
        os.fsync(f.fileno())
    os.replace(tmp, dest)


class _Keys:
    """Reads Enter presses in the background: during a run they pause it, at the end they close."""

    def __init__(self) -> None:
        self.on_line = None
        self.closing = threading.Event()
        self.closed = threading.Event()
        threading.Thread(target=self._read, daemon=True).start()

    def _read(self) -> None:
        while True:
            line = sys.stdin.readline()
            if not line:  # no keyboard (EOF)
                self.closed.set()
                return
            if self.closing.is_set():
                self.closed.set()
                return
            if self.on_line:
                self.on_line()


KEYS = None


def run() -> None:
    # Windows consoles (or redirected output) may not have "›" or "·": print a stand-in, never crash.
    for stream in (sys.stdout, sys.stderr):
        try:
            stream.reconfigure(errors="replace")
        except (AttributeError, ValueError):
            pass
    interactive = sys.stdin is not None and sys.stdin.isatty()
    # Double-clicked (no arguments): keep the window open at the end so the messages can be read.
    keep_open = interactive and len(sys.argv) == 1
    code = 0
    try:
        main(interactive)
    except SystemExit as e:
        if e.code not in (None, 0):
            print(e.code if isinstance(e.code, str) else f"Stopped (code {e.code}).", file=sys.stderr)
            code = e.code if isinstance(e.code, int) else 1
    except KeyboardInterrupt:
        print("\nStopped.")
        code = 130
    except Exception as e:  # show the problem instead of a window that vanishes
        print(f"\nSomething went wrong: {e.__class__.__name__}: {e}", file=sys.stderr)
        code = 1
    if keep_open and not SHUTTING_DOWN:
        print("\nPress Enter to close this window.", flush=True)
        if KEYS is not None:
            KEYS.closing.set()
            KEYS.closed.wait()
        else:
            try:
                input()
            except EOFError:
                pass
    sys.exit(code)


if __name__ == "__main__":
    run()
