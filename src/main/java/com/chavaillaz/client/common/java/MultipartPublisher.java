package com.chavaillaz.client.common.java;

import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.http.HttpRequest.BodyPublisher;
import java.net.http.HttpRequest.BodyPublishers;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.Flow.Subscriber;
import java.util.concurrent.Flow.Subscription;

import lombok.SneakyThrows;
import org.jspecify.annotations.Nullable;

/**
 * Body made of parts in memory and of files, which are read each time it is sent, up to the length they had first.
 * <p>
 * The publisher the JDK has for a file leaves the request without end if the file cannot be read, before Java 26, and
 * the file open if the request is given up.
 */
final class MultipartPublisher implements BodyPublisher {

    private static final int BLOCK_SIZE = 64 * 1024;

    private final List<Part> parts = new ArrayList<>();

    void add(byte[] content) {
        parts.add(new Part(content, content.length));
    }

    void add(Path file) throws IOException {
        long length = Files.size(file);
        if (length > 0) {
            parts.add(new Part(file, length));
        } else {
            // Not always empty: a pipe, for example, does not know its length
            add(Files.readAllBytes(file));
        }
    }

    /**
     * Gives the length, which the request then declares rather than sending the body in chunks.
     */
    @Override
    public long contentLength() {
        return parts.stream().mapToLong(Part::length).sum();
    }

    @Override
    public void subscribe(Subscriber<? super ByteBuffer> subscriber) {
        PartReader reader = new PartReader(parts.iterator());
        BodyPublishers.ofByteArrays(() -> reader).subscribe(new Subscriber<>() {
            @Override
            public void onSubscribe(Subscription subscription) {
                subscriber.onSubscribe(new Subscription() {
                    @Override
                    public void request(long buffers) {
                        subscription.request(buffers);
                    }

                    @Override
                    public void cancel() {
                        subscription.cancel();
                        reader.close();
                    }
                });
            }

            @Override
            public void onNext(ByteBuffer buffer) {
                subscriber.onNext(buffer);
            }

            @Override
            public void onError(Throwable error) {
                reader.close();
                subscriber.onError(error);
            }

            @Override
            public void onComplete() {
                subscriber.onComplete();
            }
        });
    }

    private record Part(Object content, long length) {

        private InputStream open() throws IOException {
            return content instanceof Path file ? Files.newInputStream(file) : new ByteArrayInputStream((byte[]) content);
        }

    }

    /**
     * Reads the parts one after the other, in blocks.
     */
    private static final class PartReader implements Iterator<byte[]> {

        private final Iterator<Part> parts;
        private @Nullable Part part;
        private InputStream content = InputStream.nullInputStream();
        private long missing;
        private boolean closed;

        private PartReader(Iterator<Part> parts) {
            this.parts = parts;
        }

        @Override
        public boolean hasNext() {
            return missing > 0 || parts.hasNext();
        }

        @Override
        @SneakyThrows
        public synchronized byte[] next() {
            if (closed) {
                throw new IOException("Request given up");
            }
            if (missing == 0) {
                part = parts.next();
                content = part.open();
                missing = part.length();
            }
            byte[] block = content.readNBytes((int) Math.min(missing, BLOCK_SIZE));
            missing -= block.length;
            if (missing == 0) {
                content.close();
            } else if (block.length == 0) {
                throw new EOFException(part.content() + " is shorter than when its request was made");
            }
            return block;
        }

        /**
         * Stops reading, once the request fails or is given up.
         */
        @SneakyThrows
        private synchronized void close() {
            closed = true;
            content.close();
        }

    }

}
