/*
 * FPTN Android Client
 * Copyright (C) 2026  Skokov Stanislav, Enin Sergey
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 *
 * Website: https://fptn.org
 */

package org.fptn.vpn.network;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;

/** Reports byte-based read progress for an index build without buffering the file. */
public final class ProgressInputStream extends FilterInputStream {
    private final long totalBytes;
    private final IndexBuildListener listener;
    private long bytesRead;
    private int lastPercent = -1;

    public ProgressInputStream(InputStream in, long totalBytes, IndexBuildListener listener) {
        super(in);
        this.totalBytes = totalBytes;
        this.listener = listener;
    }

    @Override
    public int read() throws IOException {
        int b = super.read();
        if (b >= 0) {
            advance(1);
        }
        return b;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        int read = super.read(b, off, len);
        if (read > 0) {
            advance(read);
        }
        return read;
    }

    private void advance(int count) {
        bytesRead += count;
        if (totalBytes <= 0 || listener == null) {
            return;
        }
        int percent = (int) Math.min(100L, bytesRead * 100L / totalBytes);
        if (percent != lastPercent) {
            lastPercent = percent;
            try {
                listener.onProgress(percent);
            } catch (RuntimeException ignored) {
                // A UI callback must never break index construction.
            }
        }
    }
}
