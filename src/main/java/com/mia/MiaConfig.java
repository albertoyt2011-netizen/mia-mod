package com.mia;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.file.Files;
import java.nio.file.Path;

/** Se guarda en config/mia.json (equivale a las variables y secretos del servidor de Bedrock). */
public final class MiaConfig {
    public String proveedor = "gemini";                 // "gemini" o "groq"
    public String modelo = "gemini-3.5-flash-lite";     // con groq: "openai/gpt-oss-20b"
    public String modeloRespaldo = "gemini-3.1-flash-lite";
    public String clave = "";                           // tu API key
    public int pensarCadaSegundos = 25;                 // cada cuánto decide Gemini por su cuenta; 0 = solo cuando le hablas

    public boolean materialesInfinitos = false;         // false: construye gastando los bloques de su mochila

    // Skin de Mía (se rellena solo la primera vez; también puedes pegarla a mano)
    public String skinValor = "";                       // propiedad "textures" (value) firmada por Mojang
    public String skinFirma = "";                       // propiedad "textures" (signature)
    public String skinModelo = "classic";               // "classic" o "slim" (se detecta del PNG)
    public String mineskinClave = "";                   // clave gratuita de account.mineskin.org/keys
    public String skinHuella = "";                      // se rellena solo: detecta si cambias el PNG

    public static MiaConfig load() {
        Path ruta = FabricLoader.getInstance().getConfigDir().resolve("mia.json");
        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        MiaConfig c = new MiaConfig();
        try {
            if (Files.exists(ruta)) {
                MiaConfig leido = gson.fromJson(Files.readString(ruta), MiaConfig.class);
                if (leido != null) c = leido;
            }
            Files.writeString(ruta, gson.toJson(c));
        } catch (Exception e) {
            MiaMod.LOGGER.warn("No pude leer/escribir config/mia.json", e);
        }
        return c;
    }

    public static void save(MiaConfig c) {
        Path ruta = FabricLoader.getInstance().getConfigDir().resolve("mia.json");
        Gson gson = new GsonBuilder().setPrettyPrinting().create();
        try {
            Files.writeString(ruta, gson.toJson(c));
        } catch (Exception e) {
            MiaMod.LOGGER.warn("No pude guardar config/mia.json", e);
        }
    }
}
