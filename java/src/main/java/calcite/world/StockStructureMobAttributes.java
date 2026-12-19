package calcite.world;

/** Default attribute bases from the pinned stock living-type facts. */
final class StockStructureMobAttributes {
    private StockStructureMobAttributes() {}
    record Base(String id,double value) {}
    static Base[] forType(String id) {
        return switch(id) {
            case "minecraft:villager" -> new Base[]{
                new Base("minecraft:air_drag_modifier",1.0),
                new Base("minecraft:armor",0.0),
                new Base("minecraft:armor_toughness",0.0),
                new Base("minecraft:attack_knockback",0.0),
                new Base("minecraft:below_name_distance",10.0),
                new Base("minecraft:bounciness",0.0),
                new Base("minecraft:burning_time",1.0),
                new Base("minecraft:camera_distance",4.0),
                new Base("minecraft:entity_interaction_range",0.0),
                new Base("minecraft:explosion_knockback_resistance",3.0),
                new Base("minecraft:fall_damage_multiplier",1.0),
                new Base("minecraft:follow_range",16.0),
                new Base("minecraft:friction_modifier",1.0),
                new Base("minecraft:gravity",0.08),
                new Base("minecraft:jump_strength",0.41999998688697815),
                new Base("minecraft:knockback_resistance",0.0),
                new Base("minecraft:max_absorption",0.0),
                new Base("minecraft:max_health",20.0),
                new Base("minecraft:movement_efficiency",0.0),
                new Base("minecraft:movement_speed",0.5),
                new Base("minecraft:name_tag_distance",64.0),
                new Base("minecraft:oxygen_bonus",0.0),
                new Base("minecraft:safe_fall_distance",3.0),
                new Base("minecraft:scale",1.0),
                new Base("minecraft:step_height",0.6),
                new Base("minecraft:water_movement_efficiency",0.0),
                new Base("minecraft:waypoint_transmit_range",0.0),
            };
            case "minecraft:iron_golem" -> new Base[]{
                new Base("minecraft:air_drag_modifier",1.0),
                new Base("minecraft:armor",0.0),
                new Base("minecraft:armor_toughness",0.0),
                new Base("minecraft:attack_damage",15.0),
                new Base("minecraft:attack_knockback",0.0),
                new Base("minecraft:below_name_distance",10.0),
                new Base("minecraft:bounciness",0.0),
                new Base("minecraft:burning_time",1.0),
                new Base("minecraft:camera_distance",4.0),
                new Base("minecraft:entity_interaction_range",0.0),
                new Base("minecraft:explosion_knockback_resistance",3.0),
                new Base("minecraft:fall_damage_multiplier",1.0),
                new Base("minecraft:follow_range",16.0),
                new Base("minecraft:friction_modifier",1.0),
                new Base("minecraft:gravity",0.08),
                new Base("minecraft:jump_strength",0.41999998688697815),
                new Base("minecraft:knockback_resistance",1.0),
                new Base("minecraft:max_absorption",0.0),
                new Base("minecraft:max_health",100.0),
                new Base("minecraft:movement_efficiency",0.0),
                new Base("minecraft:movement_speed",0.25),
                new Base("minecraft:name_tag_distance",64.0),
                new Base("minecraft:oxygen_bonus",0.0),
                new Base("minecraft:safe_fall_distance",3.0),
                new Base("minecraft:scale",1.0),
                new Base("minecraft:step_height",1.0),
                new Base("minecraft:water_movement_efficiency",0.0),
                new Base("minecraft:waypoint_transmit_range",0.0),
            };
            default -> throw new UnsupportedOperationException("structure mob attributes: "+id);
        };
    }
}
