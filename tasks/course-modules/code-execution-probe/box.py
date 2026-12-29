"""Hardened container + bridge in Python, as the plan's Java will do it."""
import json, os, subprocess, threading, time, uuid
IMAGE = "python:3.14.11-slim-trixie@sha256:6d1ef73b35eb9aa9e2e268517bc82e2e8ec7a74dbac397b46c70b020331084d0"
HERE = os.path.dirname(os.path.abspath(__file__))
RUNNER = open(HERE + "/runner.py").read()
def flags(name, limit):
    f = ["docker", "run", "--rm", "--interactive", "--name", name, "--label", "asd.code-execution", "--pull", "never",
         "--network", "none", "--read-only", "--ipc", "none", "--log-driver", "none",
         "--cap-drop", "ALL", "--security-opt", "no-new-privileges", "--user", "65534:65534",
         "--pids-limit", "32", "--memory", "256m", "--memory-swap", "256m", "--cpus", "1", "--ulimit", "core=0"]
    for v in ("HTTP_PROXY", "HTTPS_PROXY", "FTP_PROXY", "NO_PROXY", "ALL_PROXY"):
        f += ["--env", v + "=", "--env", v.lower() + "="]
    return f + [IMAGE, "timeout", "-s", "KILL", str(limit + 5), "python3", "-I", "-c", RUNNER]
def run(program, stubs, handle, limit=10, max_calls=200, line_cap=16000, env=None):
    """handle(name, args) -> {"result":..}|{"refused":..}. Returns dict(kind, printed, error, ms, start_ms)"""
    name = "asd-code-execution-" + uuid.uuid4().hex[:10]
    t0 = time.time()
    p = subprocess.Popen(flags(name, limit), stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE, env=env)
    killed = []
    def kill(why):
        killed.append(why); subprocess.run(["docker", "kill", name], capture_output=True)
    timer = threading.Timer(limit + 3, kill, ["time"]); timer.start()
    err = []; threading.Thread(target=lambda: err.append(p.stderr.read(4000)), daemon=True).start()
    out = {"kind": "died", "printed": "", "error": None, "start_ms": None, "calls": 0}
    try:
        while True:
            raw = p.stdout.readline(line_cap + 1)
            if not raw: break
            if len(raw) > line_cap: kill("line"); break
            try: m = json.loads(raw)
            except ValueError: kill("garbage"); break
            if m.get("ready"):
                out["start_ms"] = int((time.time() - t0) * 1000)
                p.stdin.write((json.dumps({"stubs": stubs, "program": program}) + "\n").encode()); p.stdin.flush()
            elif "call" in m:
                out["calls"] += 1
                if out["calls"] > max_calls: kill("calls"); break
                p.stdin.write((json.dumps(handle(m["call"], m["arguments"])) + "\n").encode()); p.stdin.flush()
            elif "finished" in m or "failed" in m:
                out.update(kind="finished" if "finished" in m else "failed", printed=m["printed"], error=m.get("failed"), length=m["length"]); break
    except BrokenPipeError: pass
    timer.cancel()
    t1 = time.time()
    subprocess.run(["docker", "rm", "--force", name], capture_output=True)   # always, whatever it said last
    p.kill(); p.wait(10)                                                       # the CLI hangs if nobody reads a full pipe
    out["rm_ms"] = int((time.time() - t1) * 1000)
    if killed and out["kind"] == "died": out["kind"] = killed[0]
    out["ms"] = int((time.time() - t0) * 1000); out["exit"] = p.returncode; out["stderr"] = b"".join(err).decode()[:300]
    return out
