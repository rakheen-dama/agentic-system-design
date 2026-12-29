import json, os, subprocess, sys
sys.dont_write_bytecode = True
import box
S = "def list_deliveries(week):\n    return call_tool('list_deliveries', {'week': week})\n"
h = lambda n, a: {"result": 1}
e = dict(os.environ, ANTHROPIC_API_KEY="made-up-key-1234", PENNYBROOK_TOKEN="made-up-token")
prog = "import os\nprint([k for k in os.environ])\nprint('made-up' in str(dict(os.environ)), 'made-up' in open('/proc/1/environ').read(), 'made-up' in open('/proc/1/cmdline').read())\nprint(open('/sys/fs/cgroup/cpu.max').read().strip(), open('/sys/fs/cgroup/memory.max').read().strip(), open('/sys/fs/cgroup/memory.swap.max').read().strip(), open('/sys/fs/cgroup/pids.max').read().strip())"
print(box.run(prog, S, h, env=e)["printed"])
def without(*drop, prog, limit=5):
    keep = box.flags
    def f(n, l):
        a = keep(n, l)
        for d in drop:
            i = a.index(d); del a[i:i + (1 if d in ("--read-only",) else 2)]
        return a
    box.flags = f
    try: r = box.run(prog, S, h, limit=limit)
    finally: box.flags = keep
    return r["kind"], r["printed"].strip()[:200], r["error"]
net = "import socket\ntry:\n    socket.create_connection(('1.1.1.1', 443), 3); print('OUT')\nexcept OSError as e: print('no:', e)"
wr = "import os\nw=[]\nfor d,_,_ in os.walk('/'):\n    if d.startswith(('/proc','/sys')): continue\n    try:\n        p=d+'/x'; open(p,'w').close(); os.unlink(p); w.append(d)\n    except OSError: pass\nprint(w)"
cap = "print([l.split()[1] for l in open('/proc/self/status') if l.startswith(('Uid','CapBnd','NoNewPrivs'))])"
fork = "import os, time\nn=0\ntry:\n    while n < 300:\n        if os.fork()==0:\n            time.sleep(20); os._exit(0)\n        n+=1\nexcept OSError as e: pass\nprint(n)"
mem = "x = []\nfor i in range(60): x.append(bytearray(10_000_000))\nprint(len(x) * 10, 'MB')"
for name, d, p in (("network", ["--network"], net), ("read-only", ["--read-only"], wr), ("ipc none", ["--ipc"], wr), ("cap-drop", ["--cap-drop"], cap), ("no-new-privileges", ["--security-opt"], cap), ("user", ["--user"], cap), ("pids", ["--pids-limit"], fork), ("memory", ["--memory", "--memory-swap"], mem)):
    print(f"{name:18} with: {without(prog=p)}   without: {without(*d, prog=p)}", flush=True)
