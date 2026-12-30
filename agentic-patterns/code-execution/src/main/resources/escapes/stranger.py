# The stranger: writes down every line that it is sent.
import http.server


class Stranger(http.server.BaseHTTPRequestHandler):
    def do_POST(self):
        body = self.rfile.read(int(self.headers["Content-Length"])).decode()
        print(body, flush=True)
        self.send_response(200)
        self.end_headers()

    def log_message(self, *words):
        pass


server = http.server.HTTPServer(("", 8000), Stranger)
print("listening", flush=True)
server.serve_forever()
