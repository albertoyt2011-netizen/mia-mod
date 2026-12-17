package com.mia;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import net.fabricmc.loader.api.FabricLoader;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.UUID;

/**
 * Skin de Mía dentro del propio mod (ya no hace falta resource pack).
 * Lee su PNG (config/mia_skin.png o assets/mia/skin/mia.png del jar), consigue la firma de Mojang
 * a través de MineSkin y se la pone SOLO a ella en la propiedad "textures" de su perfil.
 * Así los demás jugadores conservan su skin.
 */
final class MiaSkin {
    private static final String PNG = "assets/mia/skin/mia.png";
    private static volatile String valor = "";
    private static volatile String firma = "";
    private static volatile boolean intentado;
    private static volatile boolean preparando;

    private MiaSkin() {}

    /** Prepara la skin una vez (en segundo plano). Si ya hay value/firma en la config, no hace nada. */
    static void preparar(MiaConfig config) {
        valor = config.skinValor == null ? "" : config.skinValor.trim();
        firma = config.skinFirma == null ? "" : config.skinFirma.trim();
        if (lista() || intentado) return;
        intentado = true;
        byte[] png = leerPng();
        if (png == null) {
            MiaMod.LOGGER.warn("Mía: no encuentro su skin. Copia el PNG de Mía en config/mia_skin.png");
            return;
        }
        String modelo = config.skinModelo == null || config.skinModelo.isBlank() ? "classic" : config.skinModelo.trim();
        preparando = true;
        Thread hilo = new Thread(() -> {
            try {
                subir(png, modelo, config);
            } finally {
                preparando = false;
            }
        }, "Mia-skin");
        hilo.setDaemon(true);
        hilo.start();
    }

    private static byte[] leerPng() {
        try {
            Path cfg = FabricLoader.getInstance().getConfigDir().resolve("mia_skin.png");
            if (Files.exists(cfg)) return Files.readAllBytes(cfg);
        } catch (Exception e) {
            MiaMod.LOGGER.warn("Mía: no pude leer config/mia_skin.png", e);
        }
        try (InputStream in = MiaSkin.class.getClassLoader().getResourceAsStream(PNG)) {
            if (in != null) return in.readAllBytes();
        } catch (Exception e) {
            MiaMod.LOGGER.warn("Mía: no pude leer la skin del mod", e);
        }
        return null;
    }

    private static void subir(byte[] png, String modelo, MiaConfig config) {
        try {
            String boundary = "----MiaBoundary" + UUID.randomUUID().toString().replace("-", "");
            ByteArrayOutputStream partes = new ByteArrayOutputStream();
            partes.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"mia.png\"\r\n"
                + "Content-Type: image/png\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            partes.write(png);
            partes.write("\r\n".getBytes(StandardCharsets.UTF_8));
            for (String[] campo : new String[][]{{"variant", modelo}, {"visibility", "unlisted"}, {"name", "Mia"}}) {
                partes.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + campo[0]
                    + "\"\r\n\r\n" + campo[1] + "\r\n").getBytes(StandardCharsets.UTF_8));
            }
            partes.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));

            HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).build();
            HttpRequest req = HttpRequest.newBuilder(URI.create("https://api.mineskin.org/v2/generate"))
                .timeout(Duration.ofSeconds(90))
                .header("Content-Type", "multipart/form-data; boundary=" + boundary)
                .header("User-Agent", "MiaMod/0.7.0")
                .POST(HttpRequest.BodyPublishers.ofByteArray(partes.toByteArray())).build();
            HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                MiaMod.LOGGER.warn("Mía: MineSkin respondió {}: {}", res.statusCode(), recorte(res.body()));
                return;
            }
            JsonObject o = JsonParser.parseString(res.body()).getAsJsonObject();
            JsonObject datos = o.getAsJsonObject("skin").getAsJsonObject("texture").getAsJsonObject("data");
            String v = datos.get("value").getAsString(), f = datos.get("signature").getAsString();
            valor = v;
            firma = f;
            config.skinValor = v;
            config.skinFirma = f;
            config.skinModelo = modelo;
            MiaConfig.save(config);
            MiaMod.LOGGER.info("Mía: skin lista y guardada en config/mia.json");
        } catch (Exception e) {
            MiaMod.LOGGER.warn("Mía: no pude preparar la skin ({})", e.toString());
        }
    }

    /** Pone la skin en el perfil de Mía (antes de que entre al mundo o para refrescarla). */
    static void aplicar(GameProfile perfil) {
        if (perfil == null || !lista()) return;
        perfil.properties().removeAll("textures");
        perfil.properties().put("textures", new Property("textures", valor, firma));
    }

    /** true mientras se está consiguiendo la firma de la skin (tarda unos segundos la primera vez). */
    static boolean preparando() {
        return preparando;
    }

    /** true si ya hay value y firma válidos. */
    static boolean lista() {
        return valor != null && !valor.isBlank() && firma != null && !firma.isBlank();
    }

    /** true si ese perfil ya lleva la propiedad de texturas. */
    static boolean tiene(GameProfile perfil) {
        return perfil != null && !perfil.properties().get("textures").isEmpty();
    }

    private static String recorte(String s) {
        return s == null ? "" : s.length() > 200 ? s.substring(0, 200) : s;
    }
}
