package com.github.xandergos.terraindiffusionmc.client.curve;

import com.github.xandergos.terraindiffusionmc.client.shader.ShaderPackInstaller;
import net.irisshaders.iris.Iris;
import net.irisshaders.iris.api.v0.IrisApi;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** How much of the Earth's curve the shader pack in use draws. Touched only when Iris is installed. */
final class PackCurve {
    private static String checked;
    private static ShaderPackInstaller.Curve found = ShaderPackInstaller.Curve.NONE;

    private PackCurve() {
    }

    /** By the marker the installer wrote into the pack; read again when the pack or its file changed. */
    static ShaderPackInstaller.Curve now() {
        if (!IrisApi.getInstance().isShaderPackInUse()) return ShaderPackInstaller.Curve.NONE;
        String name = Iris.getCurrentPackName();
        Path dir = Iris.getShaderpacksDirectory();
        if (name == null || dir == null) return ShaderPackInstaller.Curve.NONE;
        Path file = dir.resolve(name);
        long changed;
        try {
            changed = Files.getLastModifiedTime(file).toMillis();
        } catch (IOException e) {
            changed = 0;
        }
        String key = name + '\n' + changed;
        if (!key.equals(checked)) {
            found = ShaderPackInstaller.curve(file);
            checked = key;
        }
        return found;
    }
}
