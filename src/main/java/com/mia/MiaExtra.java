package com.mia;

import com.google.gson.JsonParser;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.regex.Pattern;

/** Órdenes directas (base, derribo, PvP): no dependen de la IA. */
final class MiaExtra {
    private static final String BASE_BASICA = """
        [{"b":"oak_planks","de":[-3,0,0],"a":[3,3,6],"hueco":true},
         {"b":"oak_log","de":[-3,0,0],"a":[-3,3,0]},{"b":"oak_log","de":[3,0,0],"a":[3,3,0]},
         {"b":"oak_log","de":[-3,0,6],"a":[-3,3,6]},{"b":"oak_log","de":[3,0,6],"a":[3,3,6]},
         {"b":"glass","de":[-3,1,2],"a":[-3,2,4]},{"b":"glass","de":[3,1,2],"a":[3,2,4]},
         {"b":"glass","de":[-1,1,6],"a":[1,2,6]},
         {"b":"air","de":[0,0,0],"a":[0,1,0]},{"b":"oak_door","de":[0,0,0]},
         {"b":"oak_planks","de":[-3,4,0],"a":[3,4,6]},
         {"b":"crafting_table","de":[-2,0,5]},{"b":"furnace","de":[-1,0,5]},{"b":"chest","de":[2,0,5]},
         {"b":"red_bed","de":[2,0,2]},{"b":"torch","de":[-2,0,1]},{"b":"torch","de":[2,0,1]}]
        """;

    private static final Pattern PARAR = Pattern.compile("^(ya )?(para|basta|alto|paz|detente)( ya| por favor)?[!. ]*$|deja de (pelear|construir|borrar)|no (quiero )?(pelear|pvp)");
    private static final Pattern PVP = Pattern.compile("\\bpvp\\b|\\bduelo\\b|atacame|(pelea|lucha|peleemos|luchemos)( conmigo| contra mi)");
    private static final Pattern BORRAR = Pattern.compile("\\b(borra|quita|destruye|derriba|elimina|demuele)\\b.*\\b(base|construccion|construiste|construido)\\b");
    private static final Pattern IR = Pattern.compile(
        "\\b(ve|vete|vayas|ir|vuelve|regresa|vamos|entra|entrate|entres|entrar|metete|metas|meter|meterte)\\b.*\\b(base|casa|cabana|refugio)\\b");
    private static final Pattern HACER = Pattern.compile("\\b(establece|construye|haz|pon|crea|monta)\\b.*\\bbase\\b");

    private MiaExtra() {}

    /** Devuelve true si el mensaje era una orden directa y ya está atendida. */
    static boolean orden(MiaManager.Companion c, ServerPlayer owner, MiaMemory.Data mem, String texto) {
        MiaPlayer mia = c.mia;
        if (PARAR.matcher(texto).find()) {
            c.pvp = false;
            c.retoHasta = 0;
            c.tarea = null;
            c.obra = null;
            c.derribo = null;
            c.encargo = null;
            c.veta = null;
            c.tunel = null;
            c.botin = null;
            c.nether = null;
            c.juego = null;
            if (mia.isSleeping()) mia.stopSleeping();
            MiaSubir.olvidar(c);
            MiaManager.limpiarRuta(c);
            MiaManager.decir(owner, "Vale, paro.");
            return true;
        }
        long ya = mia.level().getServer().getTickCount();
        if (c.retoHasta > ya && texto.matches("(si|vale|venga|dale|claro|acepto)[!. ]*")) {
            c.retoHasta = 0;
            empezarPvp(c, owner);
            return true;
        }
        if (texto.matches("(sube|subete|sal|salte)( de (ahi|alli)| del (hoyo|agujero|pozo))?[!. ]*")) {
            int y = mia.blockPosition().getY();
            int meta = owner.level() == mia.level() && owner.getBlockY() > y ? owner.getBlockY() : y + 5;
            c.tarea = null;
            c.encargo = null;
            c.anclaY = MiaSubir.NADA;
            MiaSubir.empezar(c, meta);
            MiaManager.decir(owner, "Voy a subir.");
            return true;
        }
        // ---- dormir, botín, minería en túnel y Nether ----
        boolean niega = texto.matches(".*\\b(no|nunca|ni)\\b.*");
        if (!niega && (texto.matches(".*\\b(duerme|dormir|duermete|acuestate)\\b.*")
                || texto.matches(".*\\b(fija|marca)\\b.*\\bcama\\b.*"))) {
            c.pvp = false;
            MiaManager.decir(owner, MiaCama.ordenar(c, mia, mem, ya));
            return true;
        }
        if (!niega && texto.matches(".*\\b(recupera|recoge|busca|trae|ve por|ve a por)\\b.*\\b(tus cosas|tu equipo|tus objetos|tu botin|lo que perdiste|tu inventario)\\b.*")) {
            c.pvp = false;
            c.tarea = null;
            MiaBotin.iniciar(c, owner, mem, ya, true);
            return true;
        }
        if (!niega && (texto.matches(".*\\b(busca|consigue|mina|saca|encuentra|ve por|ve a por)\\b.*\\bdiamantes?\\b.*")
                || texto.matches(".*\\b(tunel|strip mining|mineria en rama)\\b.*"))) {
            c.pvp = false;
            String error = MiaTunel.iniciar(c, mia);
            MiaManager.decir(owner, error != null ? error : "Bajo a por diamantes.");
            return true;
        }
        if (!niega && texto.matches(".*\\b(pasate|pasarte|terminate|acabate|completa)\\b.*\\b(juego|minecraft)\\b.*")
                || !niega && texto.matches(".*\\b(mata|derrota|vence|acaba con)\\b.*\\bdragon\\b.*")) {
            c.pvp = false;
            c.tarea = null;
            mem.juegoHecho = false;
            MiaJuego.iniciar(c, mia, owner, ya);
            return true;
        }
        if (!niega && texto.matches(".*\\b(portal|nether)\\b.*")
                && texto.matches(".*\\b(construye|haz|hacer|abre|crea|monta|ve|vamos|entra|entrar|baja|ir|vete)\\b.*")) {
            c.pvp = false;
            String error = MiaNether.iniciar(c, mia, ya);
            MiaManager.decir(owner, error != null ? error : "Vamos al Nether: primero el portal.");
            return true;
        }
        if (PVP.matcher(texto).find()) {
            String pega = pega(mia, owner);
            if (pega != null) {
                MiaManager.decir(owner, pega);
            } else {
                c.aMuerte = texto.contains("a muerte");
                c.retoHasta = ya + 400;
                MiaManager.decir(owner, "Tengo " + Math.round(mia.getHealth()) + " de vida y tú " + Math.round(owner.getHealth())
                    + (c.aMuerte ? ". A muerte puedes perder tus cosas." : ". Sería amistoso: paro antes de matar.")
                    + " ¿Seguro? Escribe \"mia si\".");
            }
            return true;
        }
        if (BORRAR.matcher(texto).find()) {
            var lista = texto.contains("base") ? mem.bloquesBase : mem.bloquesObra;
            if (lista.isEmpty()) {
                MiaManager.decir(owner, "No tengo anotado ningún bloque mío de eso.");
                if (texto.contains("base")) mem.base = "";
                return true;
            }
            c.obra = null;
            c.derribo = lista;
            // de arriba abajo
            lista.sort(Comparator.comparingInt((String s) -> -Integer.parseInt(s.split(" ")[1])));
            c.tarea = "derribar";
            c.obraIntento = 0;
            MiaManager.limpiarRuta(c);
            MiaManager.decir(owner, "Voy a quitarla. Solo toco lo que puse yo.");
            return true;
        }
        if (IR.matcher(texto).find() && !texto.matches(".*\\b(no|haz|hacer|constru\\w*)\\b.*")) {
            if (irCasa(c, mem)) {
                c.pvp = false;
                c.bloqueoHasta = ya + 3600;
                MiaManager.decir(owner, "Voy para dentro.");
            } else {
                MiaManager.decir(owner, "No encuentro ninguna casa mía en la que entrar.");
            }
            return true;
        }
        if (HACER.matcher(texto).find()) {
            if (!mem.bloquesBase.isEmpty()) {
                MiaManager.decir(owner, "Ya tengo una base. Dime \"borra tu base\" primero.");
                return true;
            }
            BlockPos centro = owner.blockPosition().relative(owner.getDirection(), 6);
            mem.base = centro.getX() + " " + centro.getY() + " " + centro.getZ() + " " + mia.level().dimension();
            // si pide algo especial ("con torre", "de piedra"...) lo diseña la IA
            if (texto.matches(".*\\b(con|de piedra|castillo|torre|grande|estilo)\\b.*")) return false;
            int n = MiaObras.preparar(c, owner.blockPosition(), owner.getDirection(), JsonParser.parseString(BASE_BASICA));
            if (n > 0) {
                c.tarea = "construir";
                c.registro = mem.bloquesBase;
                c.pvp = false;
                MiaManager.limpiarRuta(c);
                MiaManager.decir(owner, "Aquí monto mi base.");
            }
            return true;
        }
        return false;
    }

    /** Motivo para no pelear ahora, o null si le parece bien. */
    private static String pega(MiaPlayer mia, ServerPlayer owner) {
        if (owner.isCreative() || owner.isSpectator()) return "Ponte en supervivencia, así no puedo hacerte nada.";
        if (owner.level() != mia.level()) return "Ni siquiera estamos en la misma dimensión.";
        if (mia.getHealth() <= 12) return "Ahora no, estoy herida. Déjame recuperarme.";
        if (owner.getHealth() <= 10) return "Ahora no, tienes poca vida.";
        if (!mia.level().getEntitiesOfClass(Mob.class, mia.getBoundingBox().inflate(12),
                m -> MiaManager.amenaza(m, mia, owner)).isEmpty()) return "¿Con monstruos encima? Primero ellos.";
        if (!MiaPuente.entorno(mia).startsWith("sin")) return "Aquí no, hay una caída peligrosa. Vamos a un sitio llano.";
        return null;
    }

    private static void empezarPvp(MiaManager.Companion c, ServerPlayer owner) {
        c.pvp = true;
        c.pvpDesde = 0;
        c.golpes = 0;
        c.fallidos = 0;
        c.vientoHasta = 0;
        c.tarea = null;
        c.obra = null;
        MiaManager.limpiarRuta(c);
        MiaManager.decir(owner, "¡En guardia! Dime \"mia para\" cuando quieras terminar.");
    }

    // ---------- derribar e ir a la base ----------

    static void derribar(MiaManager.Companion c, MiaMemory.Data mem, long ahora, boolean gratis) {
        MiaPlayer mia = c.mia;
        ServerLevel nivel = (ServerLevel) mia.level();
        if (c.derribo == null || c.derribo.isEmpty()) {
            if (mem.bloquesBase.isEmpty()) mem.base = "";
            c.derribo = null;
            MiaManager.terminarTarea(c, "has terminado de derribar lo que habías construido");
            return;
        }
        String[] p = c.derribo.get(0).split(" ", 5);
        BlockPos pos = new BlockPos(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
        if (!p[4].equals(nivel.dimension().toString())) {
            c.derribo = null;
            MiaManager.terminarTarea(c, "eso está en otra dimensión y no puedes derribarlo desde aquí");
            return;
        }
        if (!nivel.hasChunkAt(pos) || Math.hypot(pos.getX() - mia.getX(), pos.getZ() - mia.getZ()) > 5) {
            if (c.obraIntento == 0) c.obraIntento = ahora;
            if (!nivel.hasChunkAt(pos) || ahora - c.obraIntento < 100) {
                MiaManager.navegar(c, mia, ahora, pos, q -> q.distSqr(pos) <= 16, true);
                return;
            }
        }
        if (ahora % 3 != 0) return;
        // si ya no es el bloque que ella puso, no lo toca
        if (id(nivel, pos).equals(p[3])) {
            mia.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(pos));
            mia.brazo(InteractionHand.MAIN_HAND);
            nivel.destroyBlock(pos, !gratis);
        }
        c.derribo.remove(0);
        c.obraIntento = 0;
    }

    static String id(ServerLevel nivel, BlockPos pos) {
        return BuiltInRegistries.BLOCK.getKey(nivel.getBlockState(pos).getBlock()).getPath();
    }

    /** Busca un sitio bajo techo dentro de lo que construyó y manda a Mía allí. */
    static boolean irCasa(MiaManager.Companion c, MiaMemory.Data mem) {
        ServerLevel nivel = (ServerLevel) c.mia.level();
        var lista = !mem.bloquesBase.isEmpty() ? mem.bloquesBase : mem.bloquesObra;
        String dim = nivel.dimension().toString();
        ArrayList<BlockPos> bloques = new ArrayList<>();
        BlockPos ultimo = null;
        for (int i = lista.size() - 1; i >= 0; i--) { // la obra más reciente
            String[] p = lista.get(i).split(" ", 5);
            if (!p[4].equals(dim)) continue;
            BlockPos b = new BlockPos(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
            if (ultimo == null) ultimo = b;
            if (b.distSqr(ultimo) <= 24 * 24) bloques.add(b);
        }
        if (ultimo == null) return false;
        int x0 = ultimo.getX(), x1 = x0, y0 = ultimo.getY(), z0 = ultimo.getZ(), z1 = z0;
        for (BlockPos b : bloques) {
            x0 = Math.min(x0, b.getX());
            x1 = Math.max(x1, b.getX());
            y0 = Math.min(y0, b.getY());
            z0 = Math.min(z0, b.getZ());
            z1 = Math.max(z1, b.getZ());
        }
        BlockPos medio = new BlockPos((x0 + x1) / 2, y0, (z0 + z1) / 2);
        BlockPos mejor = null;
        for (BlockPos p : BlockPos.betweenClosed(x0 + 1, y0, z0 + 1, x1 - 1, y0 + 2, z1 - 1)) {
            if (!MiaRuta.sePuedeEstar(nivel, p) || !conTecho(nivel, p)) continue;
            if (mejor == null || p.distSqr(medio) < mejor.distSqr(medio)) mejor = p.immutable();
        }
        if (mejor == null) return false;
        c.casaMeta = mejor;
        c.tarea = "ir_base";
        c.obraIntento = 0;
        MiaManager.limpiarRuta(c);
        return true;
    }

    private static boolean conTecho(ServerLevel nivel, BlockPos p) {
        for (int i = 2; i <= 12; i++) {
            BlockPos a = p.above(i);
            if (!nivel.getBlockState(a).getCollisionShape(nivel, a).isEmpty()) return true;
        }
        return false;
    }

    static void irBase(MiaManager.Companion c, MiaMemory.Data mem, long ahora) {
        MiaPlayer mia = c.mia;
        BlockPos casa = c.casaMeta;
        if (casa == null) {
            c.tarea = null;
            return;
        }
        if (c.obraIntento == 0) c.obraIntento = ahora;
        if (MiaManager.navegar(c, mia, ahora, casa, q -> q.distSqr(casa) <= 1, true) == MiaManager.LLEGO) {
            c.tarea = null;
            c.modo = "stay";
            MiaManager.limpiarRuta(c);
        } else if (ahora - c.obraIntento > 600) { // 30 s sin conseguirlo
            MiaManager.terminarTarea(c, "no has conseguido entrar en tu casa: no encuentras la entrada");
        }
    }

    // ---------- PvP ----------

    /** Tiene el objeto en la mano principal o lo saca de la mochila. */
    private static boolean empunar(MiaPlayer mia, Item item) {
        if (mia.getMainHandItem().is(item)) return true;
        int j = MiaObras.buscar(mia, item);
        if (j < 0) return false;
        MiaObras.cambiar(mia, EquipmentSlot.MAINHAND, j);
        return true;
    }

    /** Lanza una carga de viento a sus pies y vuelve a la mano que tenía. */
    private static boolean lanzarViento(MiaPlayer mia) {
        int j = MiaObras.buscar(mia, Items.WIND_CHARGE);
        if (j < 0) return false;
        MiaObras.cambiar(mia, EquipmentSlot.MAINHAND, j);
        boolean lista = !mia.getCooldowns().isOnCooldown(mia.getMainHandItem());
        if (lista) {
            mia.setXRot(90.0F);
            mia.gameMode.useItem(mia, mia.level(), mia.getMainHandItem(), InteractionHand.MAIN_HAND);
            mia.brazo(InteractionHand.MAIN_HAND);
        }
        MiaObras.cambiar(mia, EquipmentSlot.MAINHAND, j);
        return lista;
    }

    private static void golpear(MiaManager.Companion c, ServerPlayer owner) {
        MiaPlayer mia = c.mia;
        float antes = owner.getHealth() + owner.getAbsorptionAmount();
        boolean cubierto = owner.isBlocking();
        mia.attack(owner);
        if (owner.getHealth() + owner.getAbsorptionAmount() < antes) c.golpes++;
        else if (!cubierto && ++c.fallidos == 5 && c.golpes == 0) {
            MiaManager.decir(owner, "(te golpeo pero el juego no te quita vida. Revisa que el PvP esté activado y que no estemos en el mismo equipo.)");
        }
        mia.brazo(InteractionHand.MAIN_HAND);
        mia.caida = 0;
    }

    /**
     * Mazo contra un monstruo: salta con una carga de viento y le cae encima. Devuelve true si se ocupa del turno.
     * Sin mazo o sin cargas de viento (y sin estar en el aire por ello) devuelve false y pelea con espada.
     */
    static boolean maza(MiaManager.Companion c, net.minecraft.world.entity.Mob foe, long ahora) {
        MiaPlayer mia = c.mia;
        ServerLevel nivel = (ServerLevel) mia.level();
        boolean tiene = mia.getMainHandItem().is(Items.MACE) || MiaObras.buscar(mia, Items.MACE) >= 0;
        if (!tiene) return false;
        boolean viento = MiaObras.buscar(mia, Items.WIND_CHARGE) >= 0;
        boolean enSalto = !mia.onGround() && !mia.isInWater() && ahora - c.vientoEn < 80;
        if (!enSalto && !viento) return false;
        double plano = Math.hypot(foe.getX() - mia.getX(), foe.getZ() - mia.getZ());
        double d = mia.distanceTo(foe);
        if (enSalto) { // en el aire: se acerca y golpea al caer
            empunar(mia, Items.MACE);
            if (mia.isUsingItem()) mia.stopUsingItem();
            if (plano > 0.8) mia.caminarHacia(foe.position(), true);
            if (ahora == c.vientoEn + 3 && mia.getDeltaMovement().y < 0.3 && mia.getY() - c.vientoY < 1.5) {
                Vec3 v = mia.getDeltaMovement();
                mia.setDeltaMovement(v.x, 1.1, v.z);
            }
            if (d <= 3.8 && mia.getDeltaMovement().y < 0 && mia.caida > 1.5) {
                mia.attack(foe);
                mia.brazo(InteractionHand.MAIN_HAND);
                mia.caida = 0;
            }
            return true;
        }
        // en el suelo: solo salta si el enemigo está cerca y hay cielo libre
        if (!mia.onGround() || ahora < c.vientoHasta || plano > 7 || plano < 2) return false;
        for (int i = 2; i <= 7; i++) {
            BlockPos arriba = mia.blockPosition().above(i);
            if (!nivel.getBlockState(arriba).getCollisionShape(nivel, arriba).isEmpty()) return false;
        }
        String t = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(foe.getType()).getPath();
        if (t.equals("creeper")) return false;
        empunar(mia, Items.MACE);
        if (mia.isUsingItem()) mia.stopUsingItem();
        c.vientoY = mia.getY();
        mia.jumpFromGround();
        if (lanzarViento(mia)) {
            c.vientoEn = ahora;
            c.vientoHasta = ahora + 70;
        }
        return true;
    }

    static void pvp(MiaManager.Companion c, ServerPlayer owner, long ahora) {
        MiaPlayer mia = c.mia;
        ServerLevel nivel = (ServerLevel) mia.level();
        if (!owner.isAlive() || owner.isCreative() || owner.isSpectator()) {
            c.pvp = false;
            MiaManager.decir(owner, "Se acabó la pelea.");
            return;
        }
        if (!c.aMuerte && (owner.getHealth() <= 6 || mia.getHealth() <= 6)) {
            c.pvp = false;
            if (mia.isUsingItem()) mia.stopUsingItem();
            MiaManager.decir(owner, owner.getHealth() <= 6 ? "Basta, que te mato. Gané yo." : "Vale, me rindo. Ganaste.");
            return;
        }
        // si te alejas te sigue y la pelea continúa
        if (owner.level() != nivel || mia.distanceTo(owner) > 32) {
            mia.teleportTo((ServerLevel) owner.level(), owner.getX(), owner.getY(), owner.getZ(),
                java.util.Set.of(), mia.getYRot(), 0.0F, false);
            MiaManager.limpiarRuta(c);
            return;
        }
        if (c.pvpDesde == 0) c.pvpDesde = ahora;
        if (ahora - c.pvpDesde == 200 && c.golpes + c.fallidos == 0) {
            MiaManager.decir(owner, "(llevo 10 s sin alcanzarte. Distancia " + Math.round(mia.distanceTo(owner))
                + ", en el suelo: " + (mia.onGround() ? "sí" : "no")
                + ", en la mano: " + mia.getMainHandItem().getHoverName().getString() + ")");
        }
        boolean maza = empunar(mia, Items.MACE);
        if (!maza && ahora % 10 == 0 && !mia.isUsingItem()) MiaManager.equiparMano(mia, MiaManager.ARMAS);
        if (ahora % 5 == 0) MiaObras.manoSecundaria(c, mia);

        mia.lookAt(EntityAnchorArgument.Anchor.EYES, owner.getEyePosition());
        double d = mia.distanceTo(owner);
        double plano = Math.hypot(owner.getX() - mia.getX(), owner.getZ() - mia.getZ());

        if (!mia.onGround() && !mia.isInWater()) { // en el aire: se dirige hacia ti y golpea al caer
            if (mia.isUsingItem()) mia.stopUsingItem();
            if (plano > 0.8) mia.caminarHacia(owner.position(), true);
            // si la carga no la levantó, se impulsa igualmente
            if (ahora == c.vientoEn + 3 && mia.getDeltaMovement().y < 0.3 && mia.getY() - c.vientoY < 1.5) {
                Vec3 v = mia.getDeltaMovement();
                mia.setDeltaMovement(v.x, 1.1, v.z);
            }
            if (d <= 3.8 && mia.getDeltaMovement().y < 0 && (!maza || mia.caida > 1.5)) golpear(c, owner);
            return;
        }

        // ataque con mazo: salto + carga de viento (si hay cielo libre)
        boolean cielo = true;
        for (int i = 2; i <= 7; i++) {
            BlockPos arriba = mia.blockPosition().above(i);
            if (!nivel.getBlockState(arriba).getCollisionShape(nivel, arriba).isEmpty()) cielo = false;
        }
        if (maza && cielo && ahora >= c.vientoHasta && plano < 9 && mia.onGround()
                && MiaObras.buscar(mia, Items.WIND_CHARGE) >= 0) {
            if (mia.isUsingItem()) mia.stopUsingItem();
            c.vientoY = mia.getY();
            mia.jumpFromGround();
            if (lanzarViento(mia)) {
                c.vientoEn = ahora;
                c.vientoHasta = ahora + 70;
            }
            return;
        }

        // cuerpo a cuerpo
        if (d > 2.8) mia.caminarHacia(owner.position(), !mia.isUsingItem());
        if (d <= 3.0 && mia.getAttackStrengthScale(0.5F) >= 1.0F) {
            if (mia.isUsingItem()) mia.stopUsingItem();
            mia.setSprinting(false);
            golpear(c, owner);
        } else if (!mia.isUsingItem() && mia.getOffhandItem().is(Items.SHIELD)
                && !mia.getCooldowns().isOnCooldown(mia.getOffhandItem())) {
            mia.startUsingItem(InteractionHand.OFF_HAND);
        }
    }
}
