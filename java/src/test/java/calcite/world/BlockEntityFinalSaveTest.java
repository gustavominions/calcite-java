package calcite.world;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

public final class BlockEntityFinalSaveTest {
    public static void main(String[] args) throws Exception {
        var record=load("lectern","{Page:10,Book:{id:written_book,components:{written_book_content:{title:\"a\",author:\"b\",pages:[\"one\",{raw:{text:\"two\",color:green}}]},custom_name:{text:label}}}}");
        assert snbt(record).contains("Page:1") && snbt(record).contains("{raw:{color:\"green\",text:\"two\"}}");
        assert problems(record).isEmpty();

        var trial=load("trial_spawner","{cooldown_ends_at:-1.5d,spawn_data:{entity:{id:wolf},equipment:{loot_table:\"qa:gear\",slot_drop_chances:{head:0.5f}}},normal_config:{spawn_range:8,simultaneous_mobs:4.0f},registered_players:[[I;0,1,0,2],[I;0,1,0,2],[I;0,0,0,1]]}");
        assert snbt(trial).contains("cooldown_ends_at:-1L") && snbt(trial).contains("minecraft:wolf") && snbt(trial).contains("qa:gear");
        assert snbt(trial).contains("registered_players:[[I;0,0,0,1],[I;0,1,0,2]]");
        assert problems(trial).isEmpty();

        var spawner=load("mob_spawner","{Delay:-2.6f,SpawnData:{entity:{id:spider},custom_spawn_rules:{sky_light_limit:9}},SpawnPotentials:[{data:{entity:{id:bat}},weight:-1},{data:{entity:{id:bee}},weight:2}]}");
        assert snbt(spawner).contains("Delay:-3s") && snbt(spawner).contains("sky_light_limit:9");
        assert snbt(spawner).contains("minecraft:bee")&&!snbt(spawner).contains("minecraft:bat");
        assert problems(spawner).getFirst().toString().contains("Value must be non-negative: -1");

        var vault=load("vault","{server_data:{state_updating_resumes_at:5.9d,items_to_eject:[{id:dirt},{id:air}]},shared_data:{display_item:{id:apple,count:0},connected_particles_range:3.0d}}");
        assert snbt(vault).contains("state_updating_resumes_at:5L") && snbt(vault).contains("connected_particles_range:3.0d");
        assert !snbt(vault).contains("items_to_eject") && !snbt(vault).contains("display_item");
        assert problems(vault).isEmpty();

        var sensor=load("sculk_sensor","{listener:{event_delay:4.9d,selector:{tick:3L,event:{game_event:step,distance:1.5f,pos:[1.0d,2.0d,3.0d],source:[I;0,1,0,5]}},event:{game_event:not_a_builtin_event,distance:1.0f,pos:[1,2,3]}}}");
        assert snbt(sensor).contains("event_delay:4") && snbt(sensor).contains("minecraft:step") && snbt(sensor).contains("tick:3L");
        assert !snbt(sensor).contains("not_a_builtin_event") && problems(sensor).isEmpty();

        var test=load("test_instance_block","{data:{test:\"qa:stub\",size:[I;5,2,7],rotation:clockwise_90,ignore_entities:0b,status:running},errors:[{pos:[I;2,3,-1],text:{text:marker,bold:1b}}]}");
        assert snbt(test).contains("test:\"qa:stub\"") && snbt(test).contains("errors:[{pos:[I;2,3,-1],text:{bold:1b,text:\"marker\"}}]");
        assert problems(test).isEmpty();

        try {
            load("jukebox","{RecordItem:{id:music_disc_cat},ticks_since_song_started:0L}");
            throw new AssertionError("named play duration was not authenticated");
        } catch(UnsupportedOperationException expected) {
            assert expected.getMessage().contains("song duration");
        }
        if(args.length==1) {
            var assets=EnvironmentOracle.open(Path.of(args[0]));
            int boundary=assets.songTicks("minecraft:cat")+20;
            var before=withAssets(assets,boundary-1);
            var after=withAssets(assets,boundary);
            assert snbt(before).contains("ticks_since_song_started:"+(boundary-1)+"L");
            assert !snbt(after).contains("ticks_since_song_started");
            assert problems(before).isEmpty() && problems(after).isEmpty();
        }
    }
    private static Map<String,Object> withAssets(EnvironmentOracle a,int ticks) {
        return BlockEntitySaveOracle.run(Map.of("id","minecraft:jukebox","problems",true,
                "snbt","{RecordItem:{id:music_disc_cat},ticks_since_song_started:"+ticks+"L}"),a);
    }
    private static Map<String,Object> load(String id,String body) {
        return BlockEntitySaveOracle.run(Map.of("id","minecraft:"+id,"snbt",body,"problems",true));
    }
    private static String snbt(Map<String,Object> output) { return output.get("snbt").toString(); }
    private static List<?> problems(Map<String,Object> output) { return (List<?>)output.get("problems"); }
}
