"""The runner as the app sees it: a process, its two pipes, and one line of JSON a message."""
import json
import pathlib
import subprocess
import sys
import threading

RUNNER = pathlib.Path(__file__).parent.parent / "runner.py"
FUNCTIONS = 'def double(number):\n    return call_tool("double", {"number": number})\n'


def run(program):
    """Plays the app: doubles numbers, refuses anything else. Returns the last message and the calls."""
    process = subprocess.Popen([sys.executable, "-I", "-c", RUNNER.read_text()], text=True, stdin=subprocess.PIPE,
                               stdout=subprocess.PIPE, stderr=subprocess.PIPE)
    alarm = threading.Timer(20, process.kill)  # a runner that hangs fails its test, and doesn't stop them all
    alarm.start()
    try:
        say = lambda message: (process.stdin.write(json.dumps(message) + "\n"), process.stdin.flush())
        assert json.loads(process.stdout.readline()) == {"ready": True}
        say({"functions": FUNCTIONS, "program": program})
        calls = []
        while "call" in (message := json.loads(process.stdout.readline())):
            assert message["call"] == "double"
            number = message["arguments"]["number"]
            calls.append(number)
            say({"result": 2 * number} if isinstance(number, int) else {"refused": "number must be a number"})
        assert process.stdout.read() == "" and process.stderr.read() == ""
        return message, calls
    finally:
        alarm.cancel()
        process.kill()
        process.communicate()


def test_a_program_asks_and_only_what_it_prints_comes_back():
    message, calls = run("numbers = [double(n) for n in (1, 2, 3)]\nprint(sum(numbers))")
    assert message == {"printed": "12\n", "error": None, "line": None}
    assert calls == [1, 2, 3]


def test_nothing_else_reaches_the_pipe():
    message, _ = run("""import os, subprocess, sys
os.write(1, b'{"printed": "forged"}\\n')
subprocess.run(["echo", "from a child"])
subprocess.run([sys.executable, "-c", "print('from Python')"])
print("to stderr", file=sys.stderr)
print("mine")""")
    assert message == {"printed": "mine\n", "error": None, "line": None}


def test_an_error_is_told_by_its_kind_and_line_and_nothing_more():
    message, _ = run('print("so far")\nweeks = {}\n\nweeks["Ada Quill, Stile End"]')
    assert message == {"printed": "so far\n", "error": "KeyError", "line": 4}
    assert run("def f(x):\n    return 1 / x\nprint(f(1))\nf(0)")[0]["line"] == 2
    assert run("import statistics\nstatistics.mean([])")[0] == {"printed": "", "error": "StatisticsError", "line": 2}
    assert run("x = 1\nprint(x")[0] == {"printed": "", "error": "SyntaxError", "line": 2}
    assert run("def f(): f()\nf()")[0]["error"] == "RecursionError"


def test_a_refused_call_is_an_error_that_a_program_can_catch():
    assert run('print(1)\ndouble("two")')[0] == {"printed": "1\n", "error": "Refused", "line": 2}
    message, calls = run('try:\n    double("two")\nexcept Refused as why:\n    print(why)\nprint(double(2))')
    assert message["printed"] == "number must be a number\n4\n"
    assert calls == ["two", 2]


def test_what_json_cannot_say_is_an_error_of_the_program():
    message, calls = run('print(1)\ndouble(float("nan"))')
    assert (message["error"], message["line"], calls) == ("ValueError", 2, [])


def test_leaving_early_is_an_end_unless_it_says_that_something_went_wrong():
    for call in ("sys.exit()", "sys.exit(0)", "sys.exit(None)"):
        assert run(f"import sys\nprint(1)\n{call}\nprint(2)")[0] == {"printed": "1\n", "error": None, "line": None}
    for call in ("sys.exit(1)", 'sys.exit("no such round")'):
        assert run(f"import sys\nprint(1)\n{call}")[0] == {"printed": "1\n", "error": "SystemExit", "line": 3}


def test_threads_are_waited_for_and_an_error_in_one_is_the_programs():
    message, _ = run("""import threading, time
def late():
    time.sleep(0.2)
    print("late")
    threading.Thread(target=lambda: (time.sleep(0.2), print("later"))).start()
threading.Thread(target=late).start()
print("first")""")
    assert message == {"printed": "first\nlate\nlater\n", "error": None, "line": None}
    message, _ = run('import threading\ndef f():\n    {}["x"]\nthreading.Thread(target=f).start()')
    assert message == {"printed": "", "error": "KeyError", "line": 3}


def test_eight_threads_get_their_own_answers():
    message, calls = run("""import threading
wrong = []
def ask(start):
    for n in range(start, start + 50):
        if double(n) != 2 * n:
            wrong.append(n)
threads = [threading.Thread(target=ask, args=(1000 * i,)) for i in range(8)]
for t in threads: t.start()
for t in threads: t.join()
print(len(wrong), "wrong")""")
    assert message["printed"] == "0 wrong\n"
    assert len(calls) == 400


def test_it_ends_as_python_itself_ends_it():
    pool = """from concurrent.futures import ThreadPoolExecutor
pool = ThreadPoolExecutor(8)
print(sum(pool.map(double, range(100))))"""
    message, calls = run(pool)
    assert message == {"printed": "9900\n", "error": None, "line": None}
    assert len(calls) == 100
    ends_a_thread = "import sys, threading\nthreading.Thread(target=sys.exit, args=(1,)).start()\nprint(1)"
    assert run(ends_a_thread)[0] == {"printed": "1\n", "error": None, "line": None}
    assert run('import atexit\natexit.register(print, "last")\nprint("first")')[0]["printed"] == "first\nlast\n"
    assert run('import sys\nprint(1)\nsys.stdout.close()\nprint(2)')[0]["printed"] == "1\n2\n"
    background = "import threading, time\nthreading.Thread(target=time.sleep, args=(60,), daemon=True).start()\nprint(1)"
    assert run(background)[0]["printed"] == "1\n"


def test_a_program_that_asks_whether_it_is_the_main_one_is():
    assert run('def main():\n    print(double(2))\nif __name__ == "__main__":\n    main()')[0]["printed"] == "4\n"
