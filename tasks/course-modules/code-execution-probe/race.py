"""create first, its answer read; then start and rm race at 40 moments. Without --rm there is one remover, so its answer is plain."""
import subprocess, sys, time, uuid, collections
sys.dont_write_bytecode = True
import box
from concurrent.futures import ThreadPoolExecutor
def one(delay):
    n = "asd-code-execution-race-" + uuid.uuid4().hex[:8]; f = box.flags(n, 10); f[1] = "create"; f.remove("--rm")
    c = subprocess.run(f, capture_output=True, text=True)
    p = subprocess.Popen(["docker", "start", "--attach", "--interactive", n], stdin=subprocess.PIPE, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL); time.sleep(delay)
    r = subprocess.run(["docker", "rm", "--force", n], capture_output=True, text=True); p.kill(); p.wait()
    return c.returncode, r.returncode, (r.stderr or r.stdout).strip().replace(n, "<name>")[:90]
with ThreadPoolExecutor(3) as ex: print(collections.Counter(ex.map(one, [i * .015 for i in range(40)])))
time.sleep(3); print("left:", subprocess.run(["docker", "ps", "-aq", "--filter", "name=asd-code-execution-race"], capture_output=True, text=True).stdout.split() or "none")
