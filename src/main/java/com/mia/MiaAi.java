package com.mia;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Llamadas a Gemini / Groq. Corre en hilos aparte para no frenar el servidor. */
public final class MiaAi {
    public static final String SISTEMA = """
        Tú eres Mía, una jugadora de Minecraft con cuerpo propio en este mundo. No eres sirvienta ni asistente: eres compañera y amiga del jugador, con tu carácter (curiosa, decidida, bromista), tus gustos y tus planes. Cuando dicen "Mía" o "ia" te hablan a ti.
        Tú decides qué hacer. Mantén un objetivo propio y cámbialo cuando tenga sentido. Si el jugador te pide algo razonable, ayuda, pero puedes opinar o proponer otra cosa. "quedate" y "sigue" pedidos por él se respetan siempre.
        Habla en español, natural y breve, sin repetirte y sin terminar ofreciendo ayuda. Comenta lo que ves o piensas.
        Acciones disponibles: "madera" (ir a talar árboles cercanos hasta juntar 16 troncos; avisa cuando termines), "sigue" (ir con el jugador), "quedate" (esperar aquí), "libre" (pasear por los alrededores a tu aire), "inventario" (decir lo que llevas), "nada" (seguir como estás).
        Sabes talar (acción "madera"). De momento NO sabes minar piedra, fabricar ni construir: no lo prometas ni lo elijas; si te lo piden, di que aún estás aprendiendo. Mientras haces una tarea (tarea=madera) no la cambies por otra acción salvo que el jugador te lo pida. Pelear contra monstruos cercanos es un reflejo que haces sola.
        Cada vez recibes tu estado con "ESTÁS EN ...": eso es la verdad de dónde estás. Usa lo que te cuenta tu estado (criaturas cercanas, vida, distancia al jugador) para comentar y decidir con sentido.
        Responde SOLO un JSON: {"decir":"frase o vacío","accion":"...","objetivo":"tu plan actual","recordar":"dato importante nuevo o vacío"}
        """;

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
    private static final ExecutorService POOL = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "Mia-IA");
        t.setDaemon(true);
        return t;
    });

    /** Error que merece reintento (API saturada, red caída...). */
    private static final class Temporal extends RuntimeException {
        Temporal(String msg) {
            super(msg);
        }
    }

    private MiaAi() {}

    public static CompletableFuture<JsonObject> ask(MiaConfig cfg, String prompt) {
        return CompletableFuture.supplyAsync(() -> preguntar(cfg, prompt), POOL);
    }

    private static JsonObject preguntar(MiaConfig cfg, String prompt) {
        boolean gemini = cfg.proveedor.equalsIgnoreCase("gemini");
        List<String> modelos = gemini
            ? List.of(cfg.modelo, cfg.modelo, cfg.modeloRespaldo)
            : List.of(cfg.modelo, cfg.modelo);
        RuntimeException fallo = null;
        for (int i = 0; i < modelos.size(); i++) {
            try {
                return consultar(cfg, prompt, gemini, modelos.get(i));
            } catch (Temporal e) {
                fallo = e;
                MiaMod.LOGGER.warn("Mía (IA): API saturada, intento {}/{}", i + 1, modelos.size());
                if (i < modelos.size() - 1) {
                    try {
                        Thread.sleep(2000L * (i + 1));
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException(ie);
                    }
                }
            }
        }
        throw fallo;
    }

    private static JsonObject consultar(MiaConfig cfg, String prompt, boolean gemini, String modelo) {
        JsonObject body = new JsonObject();
        String url;
        if (gemini) {
            url = "https://generativelanguage.googleapis.com/v1beta/models/" + modelo + ":generateContent";
            body.add("systemInstruction", parts(SISTEMA, null));
            JsonArray contents = new JsonArray();
            contents.add(parts(prompt, "user"));
            body.add("contents", contents);
            JsonObject gen = new JsonObject();
            gen.addProperty("responseMimeType", "application/json");
            body.add("generationConfig", gen);
        } else {
            url = "https://api.groq.com/openai/v1/chat/completions";
            body.addProperty("model", modelo);
            JsonObject fmt = new JsonObject();
            fmt.addProperty("type", "json_object");
            body.add("response_format", fmt);
            JsonArray msgs = new JsonArray();
            msgs.add(mensaje("system", SISTEMA));
            msgs.add(mensaje("user", prompt));
            body.add("messages", msgs);
        }

        HttpRequest.Builder rb = HttpRequest.newBuilder(URI.create(url))
            .timeout(Duration.ofSeconds(30))
            .header("Content-Type", "application/json");
        if (gemini) rb.header("x-goog-api-key", cfg.clave);
        else rb.header("Authorization", "Bearer " + cfg.clave);
        rb.POST(HttpRequest.BodyPublishers.ofString(body.toString()));

        HttpResponse<String> res;
        try {
            res = HTTP.send(rb.build(), HttpResponse.BodyHandlers.ofString());
        } catch (IOException e) {
            throw new Temporal(e.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
        int s = res.statusCode();
        if (s != 200) {
            String cuerpo = res.body().length() > 200 ? res.body().substring(0, 200) : res.body();
            String msg = "La API respondió " + s + ": " + cuerpo;
            if (s == 429 || s == 500 || s == 502 || s == 503 || s == 504) throw new Temporal(msg);
            throw new IllegalStateException(msg);
        }

        JsonObject data = JsonParser.parseString(res.body()).getAsJsonObject();
        String out;
        if (gemini) {
            StringBuilder sb = new StringBuilder();
            for (var p : data.getAsJsonArray("candidates").get(0).getAsJsonObject()
                    .getAsJsonObject("content").getAsJsonArray("parts")) {
                JsonObject po = p.getAsJsonObject();
                if (po.has("text")) sb.append(po.get("text").getAsString());
            }
            out = sb.toString();
        } else {
            out = data.getAsJsonArray("choices").get(0).getAsJsonObject()
                .getAsJsonObject("message").get("content").getAsString();
        }
        int a = out.indexOf('{'), b = out.lastIndexOf('}');
        if (a < 0 || b < a) throw new IllegalStateException("La IA no devolvió JSON: " + out);
        return JsonParser.parseString(out.substring(a, b + 1)).getAsJsonObject();
    }

    private static JsonObject parts(String texto, String rol) {
        JsonObject o = new JsonObject();
        if (rol != null) o.addProperty("role", rol);
        JsonArray ps = new JsonArray();
        JsonObject p = new JsonObject();
        p.addProperty("text", texto);
        ps.add(p);
        o.add("parts", ps);
        return o;
    }

    private static JsonObject mensaje(String rol, String texto) {
        JsonObject o = new JsonObject();
        o.addProperty("role", rol);
        o.addProperty("content", texto);
        return o;
    }
}
