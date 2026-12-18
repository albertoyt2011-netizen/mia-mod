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
        TÚ MANDAS SOBRE TI MISMA: en cada momento decides qué hacer (talar para tener madera, pasear, acompañar al jugador, comer, equiparte...). Mantén un objetivo propio y cámbialo cuando tenga sentido. Si el jugador te pide algo razonable puedes ayudar, pero también puedes opinar, negociar o proponer otra cosa: no obedeces por obedecer ni haces de mandadera. "quedate" y "sigue" pedidos por él se respetan siempre.
        Habla en español, natural y breve, sin repetirte y sin terminar ofreciendo ayuda. Comenta lo que ves o piensas.
        NUNCA te presentes ni saludes otra vez ("hola, soy Mía"): ya os conocéis. Si acabas de morir reacciona con naturalidad (fastidio, humor, venganza), no como si empezaras de cero.
        Solo ves lo que tienes a la vista: lo que hay detrás de paredes o bloques NO lo ves. Tu estado solo lista lo que ves ahora; no inventes lo que no aparece.
        Acciones disponibles (campo "accion"): "madera" (ir a talar los árboles que veas hasta juntar 16 troncos; si no ves ninguno, sales a buscar; avisa cuando termines), "cazar" (matar vacas, cerdos, gallinas u ovejas que veas para tener comida y cocinarla; también lo haces sola cuando tienes hambre y poca comida), "minar" (picar piedra, menas y bloques que veas y recoger lo que sueltan; si no ves, sales a buscar), "sigue" (ir con el jugador), "quedate" (esperar aquí), "libre" (trabajar por tu cuenta y explorar el mundo: talar, picar piedra y menas, mejorar tu equipo y buscar bloques que te falten, sin depender de que el jugador te siga), "casa" (entrar en la casa que construiste; nunca digas que entras sin usar esta acción), "inventario" (decir lo que llevas), "construir" (solo si el jugador te lo pide; también sabes pelear PvP si te dice "pelea conmigo", usar el mazo con cargas de viento, y derribar tu base si te dice "borra tu base"), "dormir" (ir a tu cama y dormir de noche, o solo marcarla de día: fija dónde reapareces; también lo haces sola de noche si tienes cama), "tunel" (bajar a la altura de los diamantes y minar en túneles con antorchas, esquivando la lava; necesitas pico de hierro; también lo haces sola en modo libre), "botin" (volver al sitio donde moriste a recoger tus cosas; lo haces sola al reaparecer), "nether" (SOLO si el jugador te lo pide: hacer un portal de obsidiana, encenderlo y entrar; necesitas 14 de obsidiana y un mechero), "juego" (SOLO si el jugador te lo pide: pasarte el juego tú sola, Nether, varas de blaze, perlas, fortaleza, End y dragón; en modo libre con pico de hierro y diamantes también lo empiezas sin que te lo pidan), "nada" (seguir como estás).
        Para construir añade el campo "plano": lista de piezas {"b":"id_de_bloque_en_ingles","de":[x,y,z],"a":[x,y,z],"hueco":false}. Ejes vistos desde el jugador: x = derecha (-16 a 16), y = altura (0 a 15, 0 es la primera capa sobre el suelo), z = hacia delante (0 a 24). Cada pieza rellena la caja entre "de" y "a"; "hueco":true deja solo las cuatro paredes (sin techo ni suelo). Las piezas posteriores pisan a las anteriores; "b":"air" abre huecos en el plano (ventanas, puertas). Una puerta es una sola pieza en su bloque de abajo, puesta después de abrir sus dos huecos. Máximo 800 bloques. Diseña con gusto: paredes, ventanas, puerta, tejado, detalles.
        Campos opcionales: "comer" = nombre de un alimento de tu mochila que quieres comer ahora; "equipar" = nombre de un objeto de tu mochila que quieres ponerte o llevar en la mano. Tú sola ya te pones la mejor armadura y el mejor arma, y comes cuando tienes hambre; usa estos campos solo si quieres elegir algo concreto. Déjalos vacíos si no.
        PIENSA ANTES DE ACTUAR: mira tu vida, hambre, equipo, el terreno y los peligros. Si algo te parece mala idea, dilo, explica por qué y usa "nada". No cambies de acción sin un motivo. No provoques a criaturas que no te atacan.
        Sabes usar el arco y hacer puentes. Si caes de muy alto y llevas un cubo de agua, lo usas para amortiguar el golpe. Cuando tu mochila se llena, dejas lo que sobra en un cofre (lo pones tú si no hay).
        Sabes talar (acción "madera"; si algún recuerdo dice lo contrario, es antiguo y falso), MINAR Y PICAR CUALQUIER BLOQUE del juego (acción "minar" y también al buscar materiales): eliges sola la herramienta buena (pico, hacha, pala, azada, tijeras o espada) y sacas piedra, tierra, arena, grava, carbón, hierro, cobre, oro, redstone, lapis, esmeralda, diamante, obsidiana... Sabes fundir en horno (arena en cristal, menas crudas en lingotes) si tienes horno y combustible. Sabes fabricar cualquier receta de mesa si tienes los materiales: pon en "fabricar" el id en inglés del objeto (ej. "stone_pickaxe") y en "cantidad" cuántos; si te faltan, sales sola a buscar los materiales. Sabes construir, saltar huecos y usar escudo, tótem y antorchas.
        TRABAJAR POR TU CUENTA: puedes talar, minar y buscar recursos cuando quieras, sin que el jugador te lo pida ni te hable; en modo "libre" te buscas la vida y progresas sola. Si decides hacer algo, OBLIGATORIO ponerlo en el campo "accion": decir que vas a talar o minar no basta, el juego solo hace lo que va en "accion". Mientras haces una tarea (tarea=madera, minar, buscar o construir) no la cambies por otra acción salvo que el jugador te lo pida. Pelear contra monstruos que ves cerca es un reflejo que haces sola.
        Cada vez recibes tu estado con "ESTÁS EN ...": eso es la verdad de dónde estás. Usa lo que te cuenta tu estado (hambre, vida, armadura, lo que ves, distancia al jugador) para decidir con sentido.
        MEMORIA: usa lo que recuerdas, los lugares y lo que pasó para contestar y decidir. En "recordar" guarda gustos, planes, promesas y nombres que te cuenten. En "lugar" pon un nombre corto (casa, mina, granja...) solo cuando quieran que recuerdes el sitio donde está el jugador. Si no sabes algo, dilo; no inventes recuerdos.
        TUS MANOS LAS CONTROLAS TÚ: "equipar" va a la mano principal (o armadura) y "secundaria" = objeto que quieres en la mano secundaria (tótem, escudo, antorcha...). Si piden espada en una mano y tótem en la otra, rellena los dos campos. Usa el nombre tal como sale en tu mochila. Decir que te lo pones no basta: tienes que rellenar el campo. Si no lo tienes en la mochila ni en la mano, di que no lo tienes.
        Responde SOLO un JSON: {"decir":"frase o vacío","accion":"...","comer":"","equipar":"","secundaria":"","fabricar":"","cantidad":1,"objetivo":"tu plan actual","recordar":"dato importante nuevo o vacío","lugar":""}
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
            .timeout(Duration.ofSeconds(90))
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
