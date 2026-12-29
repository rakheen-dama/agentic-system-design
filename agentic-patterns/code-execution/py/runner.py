"""Runs one program in the container. The app is at the other end of its pipes, one line of JSON a message."""
import atexit
import io
import json
import os
import sys
import threading
import traceback

to_app = os.fdopen(os.dup(1), "w", encoding="utf-8")
from_app = os.fdopen(os.dup(0), "r", encoding="utf-8")
nowhere = os.open(os.devnull, os.O_RDWR)
for number in (0, 1, 2):
    os.dup2(nowhere, number)       # what a child process prints must not get between the messages
one_at_a_time = threading.Lock()
end = {"error": None, "line": None}


class Refused(Exception):
    """The app said no to a call."""


def send(message):
    to_app.write(json.dumps(message, allow_nan=False) + "\n")
    to_app.flush()


def call_tool(name, arguments):
    with one_at_a_time:            # a call and its answer belong together, also when the program has threads
        send({"call": name, "arguments": arguments})
        answer = json.loads(from_app.readline())
    if "refused" in answer:
        raise Refused(answer["refused"])
    return answer["result"]


def failed(kind, error, trace):
    """Only the kind of error and the line leave the container: its message can hold a customer's data."""
    lines = [frame.lineno for frame in traceback.extract_tb(trace) if frame.filename == "program"]
    if isinstance(error, SyntaxError) and error.filename == "program":
        lines = [error.lineno]
    end.update(error=kind.__name__, line=lines[-1] if lines else None)


def run(functions, program):
    names = {"call_tool": call_tool, "Refused": Refused, "__name__": "__main__"}
    try:
        exec(compile(functions, "functions", "exec"), names)
        exec(compile(program, "program", "exec"), names)
    except SystemExit as error:
        if error.code not in (None, 0):
            failed(type(error), error, error.__traceback__)
    except BaseException as error:
        failed(type(error), error, error.__traceback__)


def thread_failed(thread):
    if thread.exc_type is not SystemExit:      # in a thread that is no error, and ends only the thread
        failed(thread.exc_type, thread.exc_value, thread.exc_traceback)


class Printed(io.StringIO):
    def close(self):
        """A program that closes its output has printed what it has printed."""


sys.stdout = printed = Printed()
threading.excepthook = thread_failed
# Python itself ends the program: it waits for threads, then runs what was registered, and this, the first, as the last.
atexit.register(lambda: send({"printed": printed.getvalue(), **end}))
send({"ready": True})
run(**json.loads(from_app.readline()))
