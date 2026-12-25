package com.chavaillaz.client.common.apache;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Content of a multipart request, which is the one written to it and, not held in memory, the files added in between.
 */
final class MultipartContent extends ByteArrayOutputStream {

    private static final int BLOCK_SIZE = 64 * 1024;

    private final List<FileContent> files = new ArrayList<>();

    /**
     * Adds a file after the content written so far, up to the length it has now.
     */
    void add(Path file) throws IOException {
        long length = Files.size(file);
        if (length > 0) {
            files.add(new FileContent(file, length, count));
        } else {
            // Not always empty: a pipe, for example, does not know its length
            writeBytes(Files.readAllBytes(file));
        }
    }

    long length() {
        return count + files.stream().mapToLong(FileContent::length).sum();
    }

    /**
     * Writes the whole content, reading the files.
     */
    @Override
    public synchronized void writeTo(OutputStream output) throws IOException {
        int written = 0;
        for (FileContent file : files) {
            output.write(buf, written, file.position() - written);
            file.writeTo(output);
            written = file.position();
        }
        output.write(buf, written, count - written);
    }

    private record FileContent(Path file, long length, int position) {

        private void writeTo(OutputStream output) throws IOException {
            try (InputStream content = Files.newInputStream(file)) {
                byte[] block;
                for (long missing = length; missing > 0; missing -= block.length) {
                    block = content.readNBytes((int) Math.min(missing, BLOCK_SIZE));
                    if (block.length == 0) {
                        throw new EOFException(file + " is shorter than when its request was made");
                    }
                    output.write(block);
                }
            }
        }

    }

}
