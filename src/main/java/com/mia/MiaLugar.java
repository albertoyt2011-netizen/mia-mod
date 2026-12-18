package com.mia;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/** Posiciones guardadas como texto en la memoria: "x y z dimensión". */
final class MiaLugar {
    private MiaLugar() {}

    static String guardar(ServerLevel nivel, BlockPos p) {
        return p.getX() + " " + p.getY() + " " + p.getZ() + " " + nivel.dimension();
    }

    /** null si el texto no es una posición válida. */
    static BlockPos pos(String s) {
        try {
            String[] t = s.split(" ", 4);
            return new BlockPos(Integer.parseInt(t[0]), Integer.parseInt(t[1]), Integer.parseInt(t[2]));
        } catch (RuntimeException e) {
            return null;
        }
    }

    static boolean mismaDim(String s, ServerLevel nivel) {
        String[] t = s.split(" ", 4);
        return t.length == 4 && t[3].equals(nivel.dimension().toString());
    }
}
