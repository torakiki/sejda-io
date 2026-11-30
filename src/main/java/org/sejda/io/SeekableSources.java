/*
 * Copyright 2018 Sober Lemur S.r.l.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.sejda.io;

import org.sejda.commons.util.IOUtils;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import static java.util.Objects.requireNonNull;

/**
 * This class consists of solely static methods to create the most appropriate {@link SeekableSource} based on the given input or to bridge {@link SeekableSource}s to the more
 * traditional {@link InputStream} or other standard I/O classes.
 *
 * @author Andrea Vacondio
 *
 */
public final class SeekableSources {

    /**
     * Threshold size in bytes where the SeekableSources method will switch to {@link MemoryMappedSeekableSource#MemoryMappedSeekableSource(File)}
     */
    public static final String MAPPED_SIZE_THRESHOLD_PROPERTY = "org.sejda.io.mapped.size.threshold";
    /**
     * If true the SeekableSources methods never use {@link MemoryMappedSeekableSource}
     */
    public static final String DISABLE_MEMORY_MAPPED_PROPERTY = "org.sejda.io.mapped.disabled";
    /**
     * Buffer size for {@link BufferedSeekableSource}
     */
    public static final String INPUT_BUFFER_SIZE_PROPERTY = "org.sejda.io.buffered.input.size";
    /**
     * @deprecated not used, {@link MemoryMappedSeekableSource} maps the whole file as a single segment
     */
    @Deprecated(since = "6.0.0", forRemoval = true)
    public static final String MEMORY_MAPPED_PAGE_SIZE_PROPERTY = "org.sejda.io.memory.mapped.page.size";

    private static final long MB_16 = 1 << 24;
    private static final String DEFAULT_TEMP_FILENAME = "SejdaIO";

    private SeekableSources() {
        // utility
    }

    /**
     * Factory method to create a {@link SeekableSource} from a {@link File}. An attempt is made to return the best {@link SeekableSource} implementation based on the size of the
     * file.
     *
     * @return a {@link SeekableSource} from the given file.
     */
    public static SeekableSource seekableSourceFrom(File file) throws IOException {
        requireNonNull(file);
        return seekableSourceFrom(file.toPath());
    }

    /**
     * Factory method to create a {@link SeekableSource} from a {@link Path}. An attempt is made to return the best {@link SeekableSource} implementation based on the size of the
     * file.
     *
     * @return a {@link SeekableSource} from the given file.
     */
    public static SeekableSource seekableSourceFrom(Path path) throws IOException {
        requireNonNull(path);
        if (!Boolean.getBoolean(DISABLE_MEMORY_MAPPED_PROPERTY) && Files.size(path) > Long.getLong(MAPPED_SIZE_THRESHOLD_PROPERTY, MB_16)) {
            return new BufferedSeekableSource(new MemoryMappedSeekableSource(path));
        }
        return new BufferedSeekableSource(new FileChannelSeekableSource(path));
    }

    /**
     * Factory method to create a {@link SeekableSource} from a {@link InputStream}. The whole stream is read and stored in a byte array with a max size of 2GB.
     *
     * @return a {@link SeekableSource} from the given stream.
     */
    public static SeekableSource inMemorySeekableSourceFrom(InputStream stream) throws IOException {
        requireNonNull(stream);
        return new ByteArraySeekableSource(IOUtils.toByteArray(stream));
    }

    /**
     * Factory method to create a {@link SeekableSource} from a byte array.
     *
     * @return a {@link SeekableSource} wrapping the given byte array.
     */
    public static SeekableSource inMemorySeekableSourceFrom(byte[] bytes) {
        requireNonNull(bytes);
        return new ByteArraySeekableSource(bytes);
    }

    /**
     * Factory method to create a {@link SeekableSource} from a {@link InputStream}. The whole stream is copied to a temporary file.
     *
     * @return a {@link SeekableSource} from the given stream.
     */
    public static SeekableSource onTempFileSeekableSourceFrom(InputStream stream) throws IOException {
        return onTempFileSeekableSourceFrom(stream, DEFAULT_TEMP_FILENAME);
    }

    /**
     * Factory method to create a {@link SeekableSource} from a {@link InputStream}. The whole stream is copied to a temporary file.
     *
     * @param filenameHint name to use for the temp file that will be created. Only its last path element is used, so the file is always created inside a temp directory of its
     *                     own, even if the hint is a path (ex. "../../some/file.pdf" creates a temp file named "file.pdf").
     * @return a {@link SeekableSource} from the given stream.
     */
    public static SeekableSource onTempFileSeekableSourceFrom(InputStream stream, String filenameHint) throws IOException {
        requireNonNull(stream);

        Path tempDir = Files.createTempDirectory("SejdaIODir");

        if (requireNonNull(tempDir.toFile().listFiles()).length > 0) {
            throw new RuntimeException("Temp dir collision: " + tempDir.toAbsolutePath());
        }

        Path temp = tempDir.resolve(lastPathElement(filenameHint));

        if (!tempDir.equals(temp.getParent())) {
            throw new IOException("Unable to create a temp file from filename hint: " + filenameHint);
        }

        if (Files.exists(temp)) {
            throw new RuntimeException("Temp file collision: " + temp.toAbsolutePath());
        }

        tempDir.toFile().deleteOnExit();
        temp.toFile().deleteOnExit();

        Files.copy(stream, temp, StandardCopyOption.REPLACE_EXISTING);
        return new BufferedSeekableSource(new FileChannelSeekableSource(temp) {
            @Override
            public void close() throws IOException {
                super.close();
                Files.deleteIfExists(temp);
                Files.deleteIfExists(tempDir);
            }
        });
    }

    /**
     * @return the last path element of the given hint, something that can be used as the name of a file without escaping the directory where it is created. The default name is
     * returned if the hint has no usable last element (ex. blank, "." or "..").
     */
    private static String lastPathElement(String filenameHint) {
        String name = new File(filenameHint).getName();
        if (name.isBlank() || ".".equals(name) || "..".equals(name)) {
            return DEFAULT_TEMP_FILENAME;
        }
        return name;
    }

    /**
     * Factory method to create an {@link OffsettableSeekableSource} from a {@link SeekableSource}
     */
    public static OffsettableSeekableSource asOffsettable(SeekableSource source) {
        requireNonNull(source);
        return new OffsettableSeekableSourceImpl(source);
    }
}
