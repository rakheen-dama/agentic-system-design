# Runs one program. The harness is at the other end of stdin and stdout, one JSON object per line.
import io, json, os, sys, threading, traceback

wire_out = os.fdopen(os.dup(1), "w", encoding="utf-8")
wire_in = os.fdopen(os.dup(0), "r", encoding="utf-8")
null = os.open(os.devnull, os.O_RDWR)
for fd in (0, 1, 2):
    os.dup2(null, fd)          # what the program or a child of it writes to stdout is not part of the protocol
one_at_a_time = threading.Lock()


def send(message):
    wire_out.write(json.dumps(message, allow_nan=False) + "\n")
    wire_out.flush()


class Refused(Exception):
    pass


def call_tool(name, arguments):
    with one_at_a_time:        # a call and its answer belong together, also when the program has threads
        send({"call": name, "arguments": arguments})
        answer = json.loads(wire_in.readline())
    if "refused" in answer:
        raise Refused(answer["refused"])
    return answer["result"]


def note(kind, error, trace):
    """How the program failed: the kind of error and the line. Its message may hold data, so it stays here."""
    lines = [f.lineno for f in traceback.extract_tb(trace) if f.filename == "program"]
    if isinstance(error, SyntaxError) and error.filename == "program":
        lines = [error.lineno]
    end.update(error=kind.__name__, line=lines[-1] if lines else None)


end = {"error": None, "line": None}
threading.excepthook = lambda e: note(e.exc_type, e.exc_value, e.exc_traceback)
send({"ready": True})
job = json.loads(wire_in.readline())
sys.stdout = printed = io.StringIO()
names = {"call_tool": call_tool, "Refused": Refused, "__name__": "__main__"}
try:
    exec(compile(job["functions"], "functions", "exec"), names)
    exec(compile(job["program"], "program", "exec"), names)
except SystemExit as e:
    if e.code not in (None, 0):
        note(type(e), e, e.__traceback__)
except BaseException as e:
    note(type(e), e, e.__traceback__)
for thread in threading.enumerate():
    if thread is not threading.current_thread() and not thread.daemon:
        thread.join()          # as Python itself does; the time limit is outside
send({"printed": printed.getvalue(), **end})
