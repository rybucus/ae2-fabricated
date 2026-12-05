/*
 * Unofficial Fabric port of Applied Energistics 2.
 * Copyright (c) 2026, Fabric port contributors.
 *
 * Licensed under the GNU Lesser General Public License v3.0 (see LICENSE).
 */

package appeng.platform.neoforge.common;

import java.io.IOException;
import java.nio.file.ClosedWatchServiceException;
import java.nio.file.Path;
import java.nio.file.StandardWatchEventKinds;
import java.nio.file.WatchKey;
import java.nio.file.WatchService;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class ConfigFileWatcher {
    private static final Logger LOG = LoggerFactory.getLogger(ConfigFileWatcher.class);
    private static final long SETTLE_MILLIS = 250;

    private static final Map<Path, Runnable> LISTENERS = new ConcurrentHashMap<>();
    private static final Set<Path> WATCHED_DIRS = new HashSet<>();
    @Nullable
    private static WatchService service;

    private ConfigFileWatcher() {
    }

    public static synchronized void watch(Path file, Runnable onChange) {
        var absolute = file.toAbsolutePath().normalize();
        var dir = absolute.getParent();
        try {
            if (service == null) {
                var newService = dir.getFileSystem().newWatchService();
                var thread = new Thread(() -> run(newService), "AE2 config watcher");
                thread.setDaemon(true);
                thread.start();
                service = newService;
            }
            if (!WATCHED_DIRS.contains(dir)) {
                dir.register(service, StandardWatchEventKinds.ENTRY_CREATE, StandardWatchEventKinds.ENTRY_MODIFY);
                WATCHED_DIRS.add(dir);
            }
            LISTENERS.put(absolute, onChange);
        } catch (IOException e) {
            LOG.warn("Cannot watch config file {} for changes", file, e);
        }
    }

    private static void run(WatchService service) {
        while (true) {
            var changed = new LinkedHashSet<Path>();
            try {
                collect(service.take(), changed);
                Thread.sleep(SETTLE_MILLIS);
                WatchKey more;
                while ((more = service.poll()) != null) {
                    collect(more, changed);
                }
            } catch (InterruptedException | ClosedWatchServiceException e) {
                return;
            }
            for (var path : changed) {
                var listener = LISTENERS.get(path);
                if (listener == null) {
                    continue;
                }
                try {
                    listener.run();
                } catch (RuntimeException e) {
                    LOG.error("Failed to apply changes of config file {}", path, e);
                }
            }
        }
    }

    private static void collect(WatchKey key, Set<Path> changed) {
        var dir = (Path) key.watchable();
        for (var event : key.pollEvents()) {
            if (event.kind() == StandardWatchEventKinds.OVERFLOW) {
                changed.addAll(LISTENERS.keySet());
            } else if (event.context() instanceof Path name) {
                changed.add(dir.resolve(name).toAbsolutePath().normalize());
            }
        }
        key.reset();
    }
}
