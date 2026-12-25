package calcite.world;

import calcite.wire.MinecraftProtocol;
import calcite.wire.NbtCodec.Tag;

/** The detached source witness from CAL-2676 plus a basic item stack. */
public final class GivenDataMigrationTest {
    private static final int V1_20_1=3465,V1_21_1=3955;
    public static void main(String[] args) {
        check("block_state","{Name:'minecraft:grass'}",V1_20_1,"{id:'minecraft:short_grass'}");
        check("block_state","{Name:'minecraft:chain',Properties:{axis:'x'}}",V1_21_1,
                "{id:'minecraft:iron_chain',properties:{axis:'x'}}");
        check("block_state","{Name:'create:shaft',Properties:{axis:'y'}}",V1_21_1,
                "{id:'create:shaft',properties:{axis:'y'}}");
        check("block_state","{Name:'minecraft:wool',Properties:{color:'red'}}",1343,"{id:'minecraft:red_wool'}");

        check("text_component","'{\"text\":\"Hopper\",\"color\":\"gold\"}'",V1_20_1,
                "{text:'Hopper',color:'gold'}");
        check("text_component","'\"plain\"'",V1_21_1,"'plain'");
        check("text_component","'{\"translate\":\"block.create.shaft\"}'",V1_21_1,
                "{translate:'block.create.shaft'}");
        check("text_component","'{\"text\":\"a\",\"clickEvent\":{\"action\":\"run_command\",\"value\":\"/say hi\"}}'",
                V1_21_1,"{text:'a',click_event:{action:'run_command',command:'/say hi'}}");

        check("structure","{size:[1,1,1],palette:[{Name:'minecraft:grass'}],blocks:[{pos:[0,0,0],state:0}],entities:[]}",
                V1_20_1,"{size:[1,1,1],palette:[{id:'minecraft:short_grass'}],blocks:[{pos:[0,0,0],state:0}],entities:[]}");
        check("structure","{size:[1,1,1],palette:[{Name:'minecraft:chest'}],blocks:[{pos:[0,0,0],state:0,nbt:{id:'minecraft:chest',Items:[{Slot:0b,id:'minecraft:grass',Count:3b}]}},{pos:[0,0,0],state:0,nbt:{id:'create:depot',Speed:4.0f}}],entities:[]}",
                V1_20_1,"{size:[1,1,1],palette:[{id:'minecraft:chest'}],blocks:[{pos:[0,0,0],state:0,nbt:{id:'minecraft:chest',Items:[{Slot:0b,id:'minecraft:short_grass',count:3}]}},{pos:[0,0,0],state:0,nbt:{id:'create:depot',Speed:4.0f}}],entities:[]}");
        check("item_stack","{id:'minecraft:grass',Count:3b}",V1_20_1,"{id:'minecraft:short_grass',count:3}");

        for(String kind:new String[]{"structure","text_component","block_state","item_stack"}) {
            Tag current=tag("{Name:'minecraft:grass'}");
            if(GivenDataMigration.upgrade(kind,current,MinecraftProtocol.DATA_VERSION)!=current
                    || GivenDataMigration.upgrade(kind,current,MinecraftProtocol.DATA_VERSION+100)!=current)
                throw new AssertionError("current/future value copied or changed: "+kind);
        }
        refuse("chunk","{}",V1_21_1,GivenDataMigration.Reason.KIND);
        refuse("chunk","{}",MinecraftProtocol.DATA_VERSION,GivenDataMigration.Reason.KIND);
        refuse("block_state","'minecraft:grass'",V1_21_1,GivenDataMigration.Reason.VALUE);
        refuse("structure","[1,2]",V1_21_1,GivenDataMigration.Reason.VALUE);
        refuse("text_component","'5'",V1_21_1,GivenDataMigration.Reason.VALUE);
        refuse("item_stack","'minecraft:stone'",V1_21_1,GivenDataMigration.Reason.VALUE);
        System.out.println("CAL-2676 detached given data: known block, text, structure and item cases, mod field retention, future versions and refusals");
    }

    private static Tag tag(String snbt) {return CommandSnbtPrefix.read(snbt,0).orElseThrow().value();}
    private static void check(String kind,String raw,int version,String expected) {
        Tag result=GivenDataMigration.upgrade(kind,tag(raw),version);
        if(!result.equals(tag(expected)))throw new AssertionError(kind+" expected "+expected+"; got "+CommandSnbtPrefix.print(result));
    }
    private static void refuse(String kind,String raw,int version,GivenDataMigration.Reason reason) {
        try {GivenDataMigration.upgrade(kind,tag(raw),version);}
        catch(GivenDataMigration.Unfixed error){if(error.reason()==reason)return;throw error;}
        throw new AssertionError("accepted "+kind+" "+raw);
    }
}
