package com.mia;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Objetivo, notas y charla reciente de Mía por jugador (<mundo>/mia_memoria.json: una por mundo). */
public final class MiaMemory {
    public static final class Data {
        public String objetivo = "";
        public List<String> notas = new ArrayList<>();
        public List<String> charla = new ArrayList<>();
        public String base = "";                                   // centro de su base
        public List<String> bloquesBase = new ArrayList<>();       // bloques que puso ella
        public List<String> bloquesObra = new ArrayList<>();
        public List<String> sucesos = new ArrayList<>();           // muertes, obras...
        public Map<String, String> lugares = new HashMap<>();      // nombre -> coordenadas
        public String cama = "";                                    // "x y z dimensión" de su cama (punto de reaparición)
        public String lugarMuerte = "";                             // dónde cayó su botín la última vez

        public void addSuceso(String s) {
            sucesos.add(s);
            while (sucesos.size() > 30) sucesos.remove(0);
        }
        public boolean presentada = false; // ya se presentó al jugador: no repite el saludo
        public int muertes = 0;
        public boolean juegoHecho = false; // ya derrotó al dragón

        public void addNota(String n) {
            if (notas.contains(n)) return;
            notas.add(n);
            while (notas.size() > 100) notas.remove(0);
        }

        public void addCharla(String t) {
            charla.add(t);
            while (charla.size() > 30) charla.remove(0);
        }
    }

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private Path ruta = FabricLoader.getInstance().getConfigDir().resolve("mia_memoria.json");
    private Map<String, Data> datos = new HashMap<>();

    /** Memoria vacía (hasta que arranca un mundo). */
    public static MiaMemory load() {
        return new MiaMemory();
    }

    /** Cada mundo tiene su propia memoria: se guarda en la carpeta del mundo (mia_memoria.json). */
    public static MiaMemory load(Path carpetaMundo) {
        MiaMemory m = new MiaMemory();
        m.ruta = carpetaMundo.resolve("mia_memoria.json");
        try {
            if (Files.exists(m.ruta)) {
                Map<String, Data> leido = GSON.fromJson(Files.readString(m.ruta), new TypeToken<Map<String, Data>>() {}.getType());
                if (leido != null) m.datos = leido;
                for (Data d : m.datos.values()) {
                    d.notas.removeIf(MiaMemory::desfasado);
                    d.charla.removeIf(MiaMemory::desfasado);
                }
            }
        } catch (Exception e) {
            MiaMod.LOGGER.warn("No pude leer la memoria de Mía", e);
        }
        return m;
    }

    /** Frases de cuando aún no sabía talar: la confunden. */
    private static boolean desfasado(String s) {
        String t = s.toLowerCase();
        return t.contains("no sé talar") || t.contains("no se talar") || t.contains("aprendiendo a talar");
    }

    public Data of(UUID jugador) {
        return datos.computeIfAbsent(jugador.toString(), k -> new Data());
    }

    public void reset(UUID jugador) {
        datos.put(jugador.toString(), new Data());
        save();
    }

    public void save() {
        try {
            Files.writeString(ruta, GSON.toJson(datos));
        } catch (Exception e) {
            MiaMod.LOGGER.warn("No pude guardar la memoria de Mía", e);
        }
    }
}
