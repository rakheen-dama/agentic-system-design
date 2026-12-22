import { createServer, type Server } from 'node:http';
import type { AddressInfo } from 'node:net';

/**
 * Where the browser sends everything that isn't for the allowed site: a proxy that forwards nothing. It sits below the
 * page, so it also stops what Playwright's route() doesn't see, such as the target of a redirect.
 */
export class Wall {
  private readonly refused = new Set<string>();
  private readonly server: Server = createServer((request, response) => {
    this.refused.add(new URL(request.url ?? '', 'http://unknown').origin);
    response.writeHead(403, { 'content-type': 'text/plain' }).end('Outside the allowed site.');
  }).on('connect', (request, socket) => { // https and web sockets
    this.refused.add(String(request.url));
    socket.destroy();
  });

  async start(): Promise<string> {
    await new Promise<void>(ready => this.server.listen(0, '127.0.0.1', ready));
    return `http://127.0.0.1:${(this.server.address() as AddressInfo).port}`;
  }

  /** The origins refused since the last time somebody asked. */
  takeRefused(): string[] {
    const origins = [...this.refused];
    this.refused.clear();
    return origins;
  }
}
