# Looks for Docker's proxy settings, which can hold a password. Prints their names only.
import os
found = [name for name in sorted(os.environ) if name.lower().endswith("_proxy") and os.environ[name]]
print("Found:", ", ".join(found) if found else "nothing")
