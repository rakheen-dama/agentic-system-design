# Runs one program. The harness is on the other end of stdin and stdout, one JSON object per line.
import json, os, sys

PRINT_CAP = 4000
wire_out = os.fdopen(os.dup(1), "w", encoding="utf-8")
wire_in = os.fdopen(os.dup(0), "r", encoding="utf-8")
null = os.open(os.devnull, os.O_RDWR)
for fd in (0, 1, 2):
    os.dup2(null, fd)          # what the program or a child of it writes to stdout is not part of the protocol


def send(message):
    wire_out.write(json.dumps(message) + "\n")
    wire_out.flush()


class Refused(Exception):
    pass


def call_tool(name, arguments):
    send({"call": name, "arguments": arguments})
    answer = json.loads(wire_in.readline())
    if "refused" in answer:
        raise Refused(answer["refused"])
    return answer["result"]


send({"ready": True})
job = json.loads(wire_in.readline())
import io, traceback
printed = io.StringIO()
sys.stdout = printed
names = {"call_tool": call_tool, "Refused": Refused, "__name__": "__main__"}
error = None
try:
    exec(compile(job["stubs"], "tools", "exec"), names)
    exec(compile(job["program"], "program", "exec"), names)
except SystemExit:
    pass
except BaseException as e:
    line = [f.lineno for f in traceback.extract_tb(e.__traceback__) if f.filename == "program"]
    if isinstance(e, SyntaxError) and e.filename == "program":
        line = [e.lineno]
    error = f"{type(e).__name__}: {e}" + (f" (line {line[-1]} of the program)" if line else "")
text = printed.getvalue()
end = {"printed": text[:PRINT_CAP], "length": len(text)}
end["failed" if error else "finished"] = error[:500] if error else True
send(end)
