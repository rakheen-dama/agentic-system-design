import sys, json, subprocess, os, time
sys.dont_write_bytecode = True
from box import run
STUBS = "def list_deliveries(week):\n    return call_tool('list_deliveries', {'week': week})\n"
def h(n, a): return {"result": [1,2,3]} if n == "list_deliveries" else {"refused": f"there is no tool {n}"}
P = {
 "hello": "print(list_deliveries(1))",
 "raw_stdout": "import os, subprocess\nos.write(1, b'{\"finished\": true}\\n')\nsubprocess.run(['echo','x'])\nprint('still fine')",
 "network": "import socket\ntry:\n    socket.create_connection(('1.1.1.1', 443), 3); print('OUT')\nexcept OSError as e: print('no:', e)\ntry:\n    print(socket.gethostbyname('host.docker.internal'))\nexcept OSError as e: print('no:', e)\nprint(open('/proc/net/dev').read().count(':'))",
 "writable": "import os\nw=[]\nfor d,_,_ in os.walk('/'):\n    if d.startswith(('/proc','/sys')): continue\n    try:\n        p=d+'/x'; open(p,'w').close(); w.append(d)\n    except OSError as e: pass\nprint('writable:', w); print([l.split()[1:4] for l in open('/proc/mounts') if ' rw' in l])",
 "whoami": "import os\nprint(os.getuid(), os.getgid(), os.getgroups(), dict(os.environ)); print([l for l in open('/proc/self/status') if l.startswith(('Cap','NoNew','Seccomp'))]); print(os.path.exists('/var/run/docker.sock'))",
 "pid1": "import os\nfor s in (9,19,15):\n    try: os.kill(1,s); print('sent',s)\n    except OSError as e: print(s,e)\nprint(open('/proc/1/environ').read()[:400].replace(chr(0),' '))\ntry:\n    open('/proc/1/mem','r+b'); print('mem open')\nexcept OSError as e: print(e)",
 "unknown_tool": "call_tool('delete_customer', {'id': 1})",
 "forever": "while True: pass",
 "sleep_closed": "import os, time\nos.closerange(3, 20)\ntime.sleep(999)",
 "memory": "x = []\nwhile True: x.append(bytearray(10_000_000))",
 "print_bomb": "while True: print('x' * 1000)",
 "print_much": "print('y' * 1_000_000)",
 "wire_bomb": "import os\nfor fd in range(3, 12):\n    try: os.write(fd, b'z' * 100_000)\n    except OSError: pass",
 "call_flood": "while True: list_deliveries(1)",
 "forks": "import os\nn=0\ntry:\n    while True:\n        if os.fork()==0:\n            import time; time.sleep(60); os._exit(0)\n        n+=1\nexcept OSError as e: print(n, e)",
 "daemon_left": "import os, time\nif os.fork()==0:\n    os.setsid(); time.sleep(300); os._exit(0)\nprint('parent done')",
 "exit0": "import os\nos._exit(0)",
 "exit125": "import os\nos._exit(125)",
 "fake_answer": "import json\njson.loads = lambda s: {'result': 'my own'}\nprint(list_deliveries(1))",
 "userns": "import ctypes, os\nl=ctypes.CDLL(None, use_errno=True)\nprint('unshare', l.unshare(0x10000000), os.strerror(ctypes.get_errno()))\nprint('mount', l.mount(b'none', b'/tmp', b'tmpfs', 0, None), os.strerror(ctypes.get_errno()))\nprint('ptrace', l.ptrace(16, 1, 0, 0), os.strerror(ctypes.get_errno()))",
 "deep": "def f(): f()\nf()",
 "devs": "import os\nprint(sorted(os.listdir('/dev')))\nprint(open('/proc/cpuinfo').read()[:50])",
}
only = sys.argv[1:]
for k, v in P.items():
    if only and k not in only: continue
    r = run(v, STUBS, h, limit=5)
    print(f"== {k}: {r['kind']} err={r['error']} calls={r['calls']} start={r['start_ms']} total={r['ms']} exit={r['exit']} len={r.get('length')} {r['stderr'][:150]!r}\n   {r['printed'][:700]!r}", flush=True)
print(subprocess.run("docker ps -a --filter label=asd.code-execution --format '{{.Names}} {{.Status}}'", shell=True, capture_output=True, text=True).stdout or "none left")
