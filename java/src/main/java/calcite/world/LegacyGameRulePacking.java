package calcite.world;

// Game rule mappings from pinned Calcite datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import calcite.wire.NbtCodec.*;
import java.util.HashMap;
import java.util.List;

/** The string-to-registry part of the 4658 level NBT fix. */
final class LegacyGameRulePacking {
    private enum Kind { BOOLEAN, INVERTED, INTEGER }
    private record Rule(String old, String name, Kind kind, int min, int max) {}
    private static final List<Rule> RULES = List.of(
            bool("allowEnteringNetherUsingPortals", "allow_entering_nether_using_portals"),
            bool("announceAdvancements", "show_advancement_messages"),
            bool("blockExplosionDropDecay", "block_explosion_drop_decay"),
            bool("commandBlockOutput", "command_block_output"),
            bool("enableCommandBlocks", "command_blocks_work"),
            bool("commandBlocksEnabled", "command_blocks_work"),
            integer("commandModificationBlockLimit", "max_block_modifications", 1, Integer.MAX_VALUE),
            inverted("disableElytraMovementCheck", "elytra_movement_check"),
            inverted("disablePlayerMovementCheck", "player_movement_check"),
            inverted("disableRaids", "raids"),
            bool("doDaylightCycle", "advance_time"),
            bool("doEntityDrops", "entity_drops"),
            bool("doImmediateRespawn", "immediate_respawn"),
            bool("doInsomnia", "spawn_phantoms"),
            bool("doLimitedCrafting", "limited_crafting"),
            bool("doMobLoot", "mob_drops"),
            bool("doMobSpawning", "spawn_mobs"),
            bool("doPatrolSpawning", "spawn_patrols"),
            bool("doTileDrops", "block_drops"),
            bool("doTraderSpawning", "spawn_wandering_traders"),
            bool("doVinesSpread", "spread_vines"),
            bool("doWardenSpawning", "spawn_wardens"),
            bool("doWeatherCycle", "advance_weather"),
            bool("drowningDamage", "drowning_damage"),
            bool("enderPearlsVanishOnDeath", "ender_pearls_vanish_on_death"),
            bool("fallDamage", "fall_damage"),
            bool("fireDamage", "fire_damage"),
            bool("forgiveDeadPlayers", "forgive_dead_players"),
            bool("freezeDamage", "freeze_damage"),
            bool("globalSoundEvents", "global_sound_events"),
            bool("keepInventory", "keep_inventory"),
            bool("lavaSourceConversion", "lava_source_conversion"),
            bool("locatorBar", "locator_bar"),
            bool("logAdminCommands", "log_admin_commands"),
            integer("maxCommandChainLength", "max_command_sequence_length", 0, Integer.MAX_VALUE),
            integer("maxCommandForkCount", "max_command_forks", 0, Integer.MAX_VALUE),
            integer("maxEntityCramming", "max_entity_cramming", 0, Integer.MAX_VALUE),
            integer("minecartMaxSpeed", "max_minecart_speed", Integer.MIN_VALUE, Integer.MAX_VALUE),
            bool("mobExplosionDropDecay", "mob_explosion_drop_decay"),
            bool("mobGriefing", "mob_griefing"),
            bool("naturalRegeneration", "natural_health_regeneration"),
            integer("playersNetherPortalCreativeDelay", "players_nether_portal_creative_delay", 0, Integer.MAX_VALUE),
            integer("playersNetherPortalDefaultDelay", "players_nether_portal_default_delay", 0, Integer.MAX_VALUE),
            integer("playersSleepingPercentage", "players_sleeping_percentage", 0, Integer.MAX_VALUE),
            bool("projectilesCanBreakBlocks", "projectiles_can_break_blocks"),
            bool("pvp", "pvp"),
            integer("randomTickSpeed", "random_tick_speed", 0, Integer.MAX_VALUE),
            bool("reducedDebugInfo", "reduced_debug_info"),
            bool("sendCommandFeedback", "send_command_feedback"),
            bool("showDeathMessages", "show_death_messages"),
            integer("snowAccumulationHeight", "max_snow_accumulation_height", 0, 8),
            bool("spawnMonsters", "spawn_monsters"),
            integer("spawnRadius", "respawn_radius", Integer.MIN_VALUE, Integer.MAX_VALUE),
            bool("spawnerBlocksEnabled", "spawner_blocks_work"),
            bool("spectatorsGenerateChunks", "spectators_generate_chunks"),
            bool("tntExplodes", "tnt_explodes"),
            bool("tntExplosionDropDecay", "tnt_explosion_drop_decay"),
            bool("universalAnger", "universal_anger"),
            bool("waterSourceConversion", "water_source_conversion"));

    private LegacyGameRulePacking() {}

    static CompoundTag pack(CompoundTag old) {
        var rules = new HashMap<>(LegacyFireRule.upgrade(old, 4657, 4658).children());
        for (String removed : List.of("spawnChunkRadius", "entitiesWithPassengersCanUsePortals", "gameLoopFunction"))
            rules.remove(removed);
        for (var rule : RULES) {
            Tag value = rules.remove(rule.old());
            if (value == null) continue;
            if (rule.kind() != Kind.INTEGER) {
                boolean truth = value instanceof StringTag text && Boolean.parseBoolean(text.value());
                value = new ByteTag((byte)(truth != (rule.kind() == Kind.INVERTED) ? 1 : 0));
            } else if (value instanceof StringTag text) {
                try {
                    int number = Integer.parseInt(text.value());
                    value = new IntTag(Math.clamp(number, rule.min(), rule.max()));
                } catch (NumberFormatException ignored) {
                    // keep unparseable rule values
                }
            }
            rules.put("minecraft:" + rule.name(), value);
        }
        return new CompoundTag(rules);
    }

    private static Rule bool(String old, String name) { return new Rule(old, name, Kind.BOOLEAN, 0, 0); }
    private static Rule inverted(String old, String name) { return new Rule(old, name, Kind.INVERTED, 0, 0); }
    private static Rule integer(String old, String name, int min, int max) { return new Rule(old, name, Kind.INTEGER, min, max); }
}
