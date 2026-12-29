package com.gisli.photoinbox;

import java.io.IOException;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Publish a verified document. A non-atomic provider must keep the old photo recoverable. */
abstract class PhotoPublisher<T> {
    abstract Set<String> names() throws IOException;
    abstract T original(String name) throws IOException;
    abstract T rename(T doc, String to) throws IOException;
    abstract void verify(T doc, String to) throws IOException;
    abstract void remove(T doc) throws IOException;

    PhotoNames.Result publish(T staged, String name, PhotoNames.Policy policy, BooleanSupplier active) throws IOException {
        Set<String> existing = names();
        T backup = null;
        if (policy == PhotoNames.Policy.REPLACE && existing.contains(name)) {
            T old = original(name);
            if (old != null && active.getAsBoolean()) {
                // Keep the old extension so the original remains visible if the provider fails.
                String fallback = "backup-" + UUID.randomUUID() + "-" + name;
                try {
                    backup = rename(old, fallback);
                } catch (IOException | RuntimeException unavailable) {
                    // Only switch to copy when the original demonstrably remains in place.
                    if (!names().contains(name)) throw unavailable;
                }
            }
        }
        T published = null;
        boolean complete = false;
        try {
            for (int attempt = 0; attempt < 4; attempt++) {
                if (!active.getAsBoolean()) throw new IOException("Stopped");
                if (policy == PhotoNames.Policy.SKIP && existing.contains(name)) return PhotoNames.Result.SKIPPED;
                String dest = backup == null ? PhotoNames.available(name, existing) : name;
                try {
                    published = rename(staged, dest);
                } catch (IOException | RuntimeException conflict) {
                    existing = names();
                    if (backup != null || !existing.contains(dest)) throw conflict;
                    continue;
                }
                verify(published,dest);
                complete = true;
                if (backup != null) {
                    try { remove(backup); } catch (IOException | RuntimeException retained) {
                        // Both photos remain accessible if cleanup is unsupported.
                    }
                }
                return dest.equals(name) ? PhotoNames.Result.SAVED : PhotoNames.Result.COPY;
            }
            throw new IOException("Directory is changing");
        } finally {
            if (!complete) {
                if (published != null) {
                    try { remove(published); } catch (IOException | RuntimeException ignored) {}
                }
                if (backup != null) {
                    try {
                        if (!names().contains(name)) rename(backup,name);
                    } catch (IOException | RuntimeException retained) {
                        // The backup remains intact in the selected directory.
                    }
                }
            }
        }
    }
}
