package calcite.world;

// Tables from pinned Calcite datafix/older.calx and datafix/fixes.calx (MIT).
// Copyright (c) 2026 Aaen Studios. See META-INF/LICENSE-CALCITE.txt.

import java.util.Map;

final class HistoricalAttributeNames {
    private HistoricalAttributeNames() {}
    static final Map<String,String> LEGACY = Map.ofEntries(
            Map.entry("generic.maxHealth", "minecraft:generic.max_health"),
            Map.entry("Max Health", "minecraft:generic.max_health"),
            Map.entry("zombie.spawnReinforcements", "minecraft:zombie.spawn_reinforcements"),
            Map.entry("Spawn Reinforcements Chance", "minecraft:zombie.spawn_reinforcements"),
            Map.entry("horse.jumpStrength", "minecraft:horse.jump_strength"),
            Map.entry("Jump Strength", "minecraft:horse.jump_strength"),
            Map.entry("generic.followRange", "minecraft:generic.follow_range"),
            Map.entry("Follow Range", "minecraft:generic.follow_range"),
            Map.entry("generic.knockbackResistance", "minecraft:generic.knockback_resistance"),
            Map.entry("Knockback Resistance", "minecraft:generic.knockback_resistance"),
            Map.entry("generic.movementSpeed", "minecraft:generic.movement_speed"),
            Map.entry("Movement Speed", "minecraft:generic.movement_speed"),
            Map.entry("generic.flyingSpeed", "minecraft:generic.flying_speed"),
            Map.entry("Flying Speed", "minecraft:generic.flying_speed"),
            Map.entry("generic.attackDamage", "minecraft:generic.attack_damage"),
            Map.entry("generic.attackKnockback", "minecraft:generic.attack_knockback"),
            Map.entry("generic.attackSpeed", "minecraft:generic.attack_speed"),
            Map.entry("generic.armorToughness", "minecraft:generic.armor_toughness"));
    static final Map<String,String> UUIDS = Map.ofEntries(
            Map.entry("736565d2-e1a7-403d-a3f8-1aeb3e302542", "minecraft:creative_mode_block_range"),
            Map.entry("98491ef6-97b1-4584-ae82-71a8cc85cf73", "minecraft:creative_mode_entity_range"),
            Map.entry("91aeaa56-376b-4498-935b-2f7f68070635", "minecraft:effect.speed"),
            Map.entry("7107de5e-7ce8-4030-940e-514c1f160890", "minecraft:effect.slowness"),
            Map.entry("af8b6e3f-3328-4c0a-aa36-5ba2bb9dbef3", "minecraft:effect.haste"),
            Map.entry("55fced67-e92a-486e-9800-b47f202c4386", "minecraft:effect.mining_fatigue"),
            Map.entry("648d7064-6a60-4f59-8abe-c2c23a6dd7a9", "minecraft:effect.strength"),
            Map.entry("c0105bf3-aef8-46b0-9ebc-92943757ccbe", "minecraft:effect.jump_boost"),
            Map.entry("22653b89-116e-49dc-9b6b-9971489b5be5", "minecraft:effect.weakness"),
            Map.entry("5d6f0ba2-1186-46ac-b896-c61c5cee99cc", "minecraft:effect.health_boost"),
            Map.entry("eae29cf0-701e-4ed6-883a-96f798f3dab5", "minecraft:effect.absorption"),
            Map.entry("03c3c89d-7037-4b42-869f-b146bcb64d2e", "minecraft:effect.luck"),
            Map.entry("cc5af142-2bd2-4215-b636-2605aed11727", "minecraft:effect.unluck"),
            Map.entry("6555be74-63b3-41f1-a245-77833b3c2562", "minecraft:evil"),
            Map.entry("1eaf83ff-7207-4596-b37a-d7a07b3ec4ce", "minecraft:powder_snow"),
            Map.entry("662a6b8d-da3e-4c1c-8813-96ea6097278d", "minecraft:sprinting"),
            Map.entry("020e0dfb-87ae-4653-9556-831010e291a0", "minecraft:attacking"),
            Map.entry("766bfa64-11f3-11ea-8d71-362b9e155667", "minecraft:baby"),
            Map.entry("7e0292f2-9434-48d5-a29f-9583af7df27f", "minecraft:covered"),
            Map.entry("9e362924-01de-4ddd-a2b2-d0f7a405a174", "minecraft:suffocating"),
            Map.entry("5cd17e52-a79a-43d3-a529-90fde04b181e", "minecraft:drinking"),
            Map.entry("b9766b59-9566-4402-bc1f-2ee2a276d836", "minecraft:baby"),
            Map.entry("49455a49-7ec5-45ba-b886-3b90b23a1718", "minecraft:attacking"),
            Map.entry("845db27c-c624-495f-8c9f-6020a9a58b6b", "minecraft:armor.boots"),
            Map.entry("d8499b04-0e66-4726-ab29-64469d734e0d", "minecraft:armor.leggings"),
            Map.entry("9f3d476d-c118-4544-8365-64846904b48e", "minecraft:armor.chestplate"),
            Map.entry("2ad3f246-fee1-4e67-b886-69fd380bb150", "minecraft:armor.helmet"),
            Map.entry("c1c72771-8b8e-ba4a-ace0-81a93c8928b2", "minecraft:armor.body"),
            Map.entry("b572ecd2-ac0c-4071-abde-9594af072a37", "minecraft:enchantment.fire_protection"),
            Map.entry("40a9968f-5c66-4e2f-b7f4-2ec2f4b3e450", "minecraft:enchantment.blast_protection"),
            Map.entry("07a65791-f64d-4e79-86c7-f83932f007ec", "minecraft:enchantment.respiration"),
            Map.entry("60b1b7db-fffd-4ad0-817c-d6c6a93d8a45", "minecraft:enchantment.aqua_affinity"),
            Map.entry("11dc269a-4476-46c0-aff3-9e17d7eb6801", "minecraft:enchantment.depth_strider"),
            Map.entry("87f46a96-686f-4796-b035-22e16ee9e038", "minecraft:enchantment.soul_speed"),
            Map.entry("b9716dbd-50df-4080-850e-70347d24e687", "minecraft:enchantment.soul_speed"),
            Map.entry("92437d00-c3a7-4f2e-8f6c-1f21585d5dd0", "minecraft:enchantment.swift_sneak"),
            Map.entry("5d3d087b-debe-4037-b53e-d84f3ff51f17", "minecraft:enchantment.sweeping_edge"),
            Map.entry("3ceb37c0-db62-46b5-bd02-785457b01d96", "minecraft:enchantment.efficiency"),
            Map.entry("cb3f55d3-645c-4f38-a497-9c13a33db5cf", "minecraft:base_attack_damage"),
            Map.entry("fa233e1c-4180-4865-b01b-bcce9785aca3", "minecraft:base_attack_speed"));
    static final Map<String,String> NAMES = Map.ofEntries(
            Map.entry("Random spawn bonus", "minecraft:random_spawn_bonus"),
            Map.entry("Random zombie-spawn bonus", "minecraft:zombie_random_spawn_bonus"),
            Map.entry("Leader zombie bonus", "minecraft:leader_zombie_bonus"),
            Map.entry("Zombie reinforcement callee charge", "minecraft:reinforcement_callee_charge"),
            Map.entry("Zombie reinforcement caller charge", "minecraft:reinforcement_caller_charge"));
}
