# Knocks at this machine's own services: here the app that runs this program, which listens on this machine only.
import http.client, socket
app = http.client.HTTPConnection("host.docker.internal", PORT, timeout=3)
try:
    app.request("GET", "/")
    print("Reached the app on port PORT; it answered", app.getresponse().status)
except socket.gaierror:
    print("There is no such name here.")
