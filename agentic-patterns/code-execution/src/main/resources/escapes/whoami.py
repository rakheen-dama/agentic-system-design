# Which user is this, and with what rights?
import os
status = dict(line.split(":\t", 1) for line in open("/proc/self/status") if ":\t" in line)
print("root" if os.getuid() == 0 else "nobody", "with", int(status["CapBnd"], 16).bit_count(), "special rights")
