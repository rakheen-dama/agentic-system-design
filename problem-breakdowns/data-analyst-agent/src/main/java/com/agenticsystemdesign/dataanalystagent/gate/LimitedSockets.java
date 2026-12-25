package com.agenticsystemdesign.dataanalystagent.gate;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import javax.net.SocketFactory;

/**
 * Connections that read at most 5 MB, whatever Postgres sends. The driver's own limit, {@code maxResultBuffer}, counts
 * rows only: a query that caused a notice for every row it read filled 2 GB of this app's memory in five seconds.
 */
public class LimitedSockets extends SocketFactory {

    private static final long MOST_BYTES = 5_000_000;

    static class TooMuch extends IOException { }

    /** The only one that Postgres's driver calls. */
    @Override
    public Socket createSocket() {
        return new Socket() {
            @Override
            public InputStream getInputStream() throws IOException {
                return new Limited(super.getInputStream());
            }
        };
    }

    private static class Limited extends FilterInputStream {

        private long read;

        Limited(InputStream in) {
            super(in);
        }

        @Override
        public int read(byte[] into, int offset, int length) throws IOException {
            int count = super.read(into, offset, length);
            read += count;
            if (read > MOST_BYTES) {
                throw new TooMuch();
            }
            return count;
        }

        @Override
        public int read() throws IOException {
            byte[] one = new byte[1];
            return read(one, 0, 1) < 0 ? -1 : one[0] & 0xff;
        }
    }

    @Override
    public Socket createSocket(String host, int port) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Socket createSocket(String host, int port, InetAddress localHost, int localPort) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Socket createSocket(InetAddress host, int port) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Socket createSocket(InetAddress host, int port, InetAddress localHost, int localPort) {
        throw new UnsupportedOperationException();
    }
}
