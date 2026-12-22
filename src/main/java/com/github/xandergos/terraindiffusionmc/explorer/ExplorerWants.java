package com.github.xandergos.terraindiffusionmc.explorer;

import com.github.xandergos.terraindiffusionmc.pipeline.LocalTerrainProvider;
import com.sun.net.httpserver.HttpHandler;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * What the pages still wait for. A page numbers its map tiles (header {@code X-TD-Want: page.number}) and tells when its
 * view has moved on or it is closed ({@code POST /api/drop}): the server cannot see that by itself, and would go on
 * making terrain nobody looks at while the tiles in view wait. A tile nobody waits for any more is not begun, or
 * stops before the next window of a terrain model ({@link LocalTerrainProvider.Wish}).
 */
final class ExplorerWants {

    private ExplorerWants() {}

    /** One tile asked for by a page. */
    static final class Want {
        /** Done when the page no longer waits for it. */
        final CompletableFuture<Void> dropped = new CompletableFuture<>();
        private final List<Making> makings = new ArrayList<>(2);
        private final String id;

        Want(String id) {
            this.id = id;
        }

        boolean gone() {
            return dropped.isDone();
        }

        private void drop() {
            dropped.complete(null);
            List<Making> l;
            synchronized (makings) {
                l = new ArrayList<>(makings);
            }
            for (Making m : l) m.leave(this);
        }
    }

    /** A tile being made, for all who wait for it: it is let go when the last of them is gone. */
    static final class Making {
        final CompletableFuture<byte[]> result = new CompletableFuture<>();
        final LocalTerrainProvider.Wish wish = new LocalTerrainProvider.Wish();
        private final List<Want> wants = new ArrayList<>(2);
        /** Somebody waits who never leaves: an export, a search, the server itself. */
        private boolean always;

        Making(Want first) {
            join(first);
        }

        /** Another one waits for it (null: one who never leaves). A tile already let go cannot be joined; its result tells. */
        void join(Want w) {
            synchronized (this) {
                if (w == null) {
                    always = true;
                    return;
                }
                wants.add(w);
            }
            synchronized (w.makings) {
                w.makings.add(this);
            }
            if (w.gone()) leave(w);
        }

        void leave(Want w) {
            synchronized (this) {
                if (!wants.remove(w) || always || !wants.isEmpty()) return;
            }
            wish.drop();
        }
    }

    private static final ThreadLocal<Want> CURRENT = new ThreadLocal<>();
    private static final Map<String, Want> OPEN = new HashMap<>();
    /** Dropped before they arrived (the browser and the server do not keep their order), the latest few. */
    private static final Map<String, Boolean> EARLY = new LinkedHashMap<>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> e) {
            return size() > 256;
        }
    };

    /** The page's want this thread works for, or null: then the terrain is needed in any case. */
    static Want current() {
        return CURRENT.get();
    }

    /** Whether the page still waits for what this thread has made for it. */
    static boolean waiting() {
        Want w = CURRENT.get();
        return w == null || !w.gone();
    }

    /**
     * A handler for map tiles: on the heavy threads, its want known from the request's arrival, also while it waits for a
     * free thread. One dropped meanwhile is answered 410 (whoever only sees its connection close may ask again).
     */
    static HttpHandler tile(HttpHandler h) {
        HttpHandler guarded = ExplorerServer.guard(ex -> {
            if (waiting()) h.handle(ex);
            if (ex.getResponseCode() < 0 && !waiting()) {
                ex.getResponseHeaders().set("Cache-Control", "no-store");
                ex.sendResponseHeaders(410, -1);
            }
        });
        return ex -> {
            String id = ex.getRequestHeaders().getFirst("X-TD-Want");
            Want w = id != null && id.length() < 45 ? new Want(id) : null;
            if (w != null) {
                boolean early;
                synchronized (OPEN) {
                    early = EARLY.remove(id) != null;
                    if (!early) OPEN.put(id, w);
                }
                if (early) w.drop();
            }
            ExplorerServer.heavy(e -> {
                try {
                    CURRENT.set(w);
                    guarded.handle(e);
                } finally {
                    CURRENT.remove();
                    if (w != null) synchronized (OPEN) {
                        OPEN.remove(w.id, w);
                    }
                }
            }).handle(ex);
        };
    }

    /** The explorer is closed. */
    static void close() {
        synchronized (OPEN) {
            OPEN.clear();
            EARLY.clear();
        }
    }

    /** A page no longer waits for these of its tiles. */
    static void drop(String page, Collection<Long> numbers) {
        List<Want> l = new ArrayList<>();
        synchronized (OPEN) {
            for (long n : numbers) {
                String id = page + "." + n;
                Want w = OPEN.remove(id);
                if (w != null) l.add(w);
                else EARLY.put(id, true);
            }
        }
        for (Want w : l) w.drop();
    }
}
