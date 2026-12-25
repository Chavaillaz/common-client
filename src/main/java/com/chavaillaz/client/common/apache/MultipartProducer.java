package com.chavaillaz.client.common.apache;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import org.apache.hc.core5.http.nio.AsyncEntityProducer;
import org.apache.hc.core5.http.nio.DataStreamChannel;
import org.jspecify.annotations.Nullable;

/**
 * Body of a multipart request, whose files are read while it is sent.
 * <p>
 * The client asks for it in a thread its other requests share, which a slow disk would stop: the files are read in a
 * thread of their own, which waits for its part when the service is the slower one.
 */
final class MultipartProducer implements AsyncEntityProducer {

    private final MultipartContent content;
    private final CompletableFuture<?> exchange;
    private @Nullable Writer writer;

    /**
     * Creates the body of a request.
     *
     * @param content  The content to send, again each time the client repeats the request
     * @param exchange The future response, which fails with the reading of a file
     */
    MultipartProducer(MultipartContent content, CompletableFuture<?> exchange) {
        this.content = content;
        this.exchange = exchange;
        exchange.whenComplete((response, failure) -> {
            if (failure != null) {
                releaseResources();
            }
        });
    }

    @Override
    public synchronized void produce(DataStreamChannel channel) throws IOException {
        if (exchange.isCompletedExceptionally()) {
            // Closes the connection, which over HTTP/2 would wait for the rest of the body
            throw new IOException("Request ended before its body");
        }
        if (writer != null) {
            writer.flush(channel);
        } else {
            writer = new Writer(channel);
            Thread thread = new Thread(writer, "httpclient-upload");
            thread.setDaemon(true);
            thread.start();
        }
    }

    @Override
    public synchronized int available() {
        if (exchange.isCompletedExceptionally()) {
            // The client only asks for a body that has something to send
            return 1;
        }
        return writer != null ? writer.available() : 0;
    }

    @Override
    public void failed(Exception cause) {
        releaseResources();
    }

    /**
     * Stops reading the files, at the end of the request or before the client repeats it.
     */
    @Override
    public synchronized void releaseResources() {
        if (writer != null) {
            writer.stop();
            writer = null;
        }
    }

    @Override
    public boolean isRepeatable() {
        return true;
    }

    @Override
    public long getContentLength() {
        return content.length();
    }

    /**
     * Gives nothing, the request having the type in its headers.
     */
    @Override
    public @Nullable String getContentType() {
        return null;
    }

    @Override
    public @Nullable String getContentEncoding() {
        return null;
    }

    @Override
    public boolean isChunked() {
        return false;
    }

    @Override
    public Set<String> getTrailerNames() {
        return Set.of();
    }

    /**
     * Reads the content once, up to a full buffer ahead of the client.
     */
    @RequiredArgsConstructor
    private final class Writer extends OutputStream implements Runnable {

        private final DataStreamChannel channel;
        private final ByteBuffer buffer = ByteBuffer.allocate(64 * 1024);
        private boolean complete;
        private boolean stopped;

        @Override
        public void run() {
            try {
                content.writeTo(this);
                complete();
                channel.requestOutput();
            } catch (Throwable failure) {
                // A writer is also stopped for the client to repeat the request, with another one
                if (!isStopped()) {
                    exchange.completeExceptionally(failure);
                }
            }
        }

        @Override
        public void write(int value) throws IOException {
            write(new byte[] {(byte) value});
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            int count = 0;
            while (count < length) {
                count += put(bytes, offset + count, length - count);
                channel.requestOutput();
            }
        }

        @SneakyThrows(InterruptedException.class)
        private synchronized int put(byte[] bytes, int offset, int length) throws IOException {
            while (!stopped && !buffer.hasRemaining()) {
                wait();
            }
            if (stopped) {
                throw new IOException("Request ended before its body");
            }
            int count = Math.min(length, buffer.remaining());
            buffer.put(bytes, offset, count);
            return count;
        }

        private synchronized void complete() {
            complete = true;
        }

        private synchronized void stop() {
            stopped = true;
            notifyAll();
        }

        private synchronized boolean isStopped() {
            return stopped;
        }

        private synchronized int available() {
            return buffer.position();
        }

        private synchronized void flush(DataStreamChannel channel) throws IOException {
            if (buffer.position() > 0) {
                buffer.flip();
                channel.write(buffer);
                buffer.compact();
                notifyAll();
            }
            if (complete && buffer.position() == 0) {
                channel.endStream();
            }
        }

    }

}
