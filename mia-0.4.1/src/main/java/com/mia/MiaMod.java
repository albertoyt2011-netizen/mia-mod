package com.mia;

import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class MiaMod implements ModInitializer {
    public static final String ID = "mia";
    public static final Logger LOGGER = LoggerFactory.getLogger("Mia");

    @Override
    public void onInitialize() {
        MiaManager.init();
        LOGGER.info("Mía 0.4.1 cargada.");
    }
}
