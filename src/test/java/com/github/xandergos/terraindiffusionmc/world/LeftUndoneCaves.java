package com.github.xandergos.terraindiffusionmc.world;

/** For the check of the caves: what becomes of a chunk's step that ends in this way ({@link LeftUndone}). */
public final class LeftUndoneCaves {
    private LeftUndoneCaves() {
    }

    public static String step(RuntimeException end) {
        try {
            var f = LeftUndone.caves(() -> {
                throw end;
            });
            return f.handle((c, e) -> LeftUndone.unwanted(e) ? "left undone" : "done").join();
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }
}
