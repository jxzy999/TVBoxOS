package com.github.tvbox.osc.server;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;

final class TransferStore {
    /** Keep unfinished copies out of the list shown by both the TV and the web page. */
    static File save(File directory, String name, String tempPath) throws IOException {
        File staged = File.createTempFile(".upload-", ".part", directory.getParentFile());
        try {
            // NanoHTTPD represents an empty file part with an empty path.
            if (!tempPath.isEmpty()) {
                try (FileInputStream input = new FileInputStream(tempPath);
                     FileOutputStream output = new FileOutputStream(staged)) {
                    byte[] buffer = new byte[64 * 1024];
                    int count;
                    while ((count = input.read(buffer)) != -1) output.write(buffer, 0, count);
                }
            }
            return publish(staged, directory, name);
        } finally {
            if (staged.exists()) staged.delete();
        }
    }

    private static synchronized File publish(File staged, File directory, String name) throws IOException {
        File target = new File(directory, name);
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String extension = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; target.exists(); i++) {
            target = new File(directory, base + " (" + i + ")" + extension);
        }
        if (!staged.renameTo(target)) throw new IOException("Cannot save upload");
        return target;
    }
}
