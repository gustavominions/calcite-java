package calcite.runtime;

import calcite.command.StockCommandTree;
import calcite.command.StockParticleArguments;
import calcite.game.AuthoritativeMovement;
import calcite.game.Vec3;
import calcite.wire.*;
import calcite.wire.PlayParticlePackets.*;
import java.util.List;
import java.util.ArrayList;
import java.util.UUID;

public final class StockParticleCommandTest {
    private static PreparedCohortService.Player player(int id,double x,String dim) {
        var pos=new Vec3(x,64,0);
        var zero=new Vec3(0,0,0);
        var physics=new AuthoritativeMovement.Physics(pos,zero,false,false,false,false,null,false);
        var motion=new AuthoritativeMovement.Snapshot(physics,new AuthoritativeMovement.Angles(0,0),
                AuthoritativeMovement.Profile.SURVIVAL,pos,pos,zero,0,0,0,false,0,true,false);
        return new PreparedCohortService.Player(new UUID(0,id),"peer"+id,id,dim,motion);
    }
    private static final class Access implements PreparedCohortService.CommandAccess {
        final List<List<UUID>> recipients=new ArrayList<>();
        final List<byte[]> packets=new ArrayList<>();
        public boolean give(List<UUID> players,ScalarItemStacks.Stack stack,int count){throw new AssertionError();}
        public void sendTo(List<UUID> who,byte[] body){recipients.add(List.copyOf(who));packets.add(body);}
    }
    public static void main(String[] args)throws Exception {
        var dust=StockParticleArguments.decode("minecraft:dust{color:[0.125,0.25,0.75],scale:3.0}");
        assert dust.equals(new Particle(Type.DUST,new Dust(0xff1f3fbf,3f))):dust;
        assert StockParticleArguments.decode("effect{power:0.5f}").equals(new Particle(Type.EFFECT,new Spell(-1,.5f)));
        assert StockParticleArguments.decode("vibration{destination:{type:block,pos:[I;2,3,4]},arrival_in_ticks:7}")
            .equals(new Particle(Type.VIBRATION,new BlockVibration(new calcite.world.BlockPos(2,3,4),7)));
        var item=StockParticleArguments.decode("item{item:{id:stick,count:2}}");
        assert item.type()==Type.ITEM&&((ItemTemplate)item.options()).stack().count()==2;
        for(String invalid:List.of("current_down{radius:-1}","bubble_column_up{pop_chance:2}",
                "item{item:minecraft:air}","dust{color:[0,0,1],scale:0}")) {
            // use quoted resource location in NBT when needed; either way invalid must not encode.
            try{StockParticleArguments.decode(invalid);throw new AssertionError("accepted "+invalid);}
            catch(IllegalArgumentException expected){}
        }
        var nativeInputs=new ArrayList<>(List.of("flame","smoke","firefly"));
        for(String block:List.of("block","block_marker","falling_dust","dust_pillar","block_crumble"))
            nativeInputs.add(block+"{block_state:stone}");
        nativeInputs.addAll(List.of("geyser{water_blocks:4}","geyser_plume{water_blocks:2}",
                "geyser_base{water_blocks:5,burst_impulse_base:0.5f}",
                "geyser_poof{water_blocks:2,burst_impulse_base:0.125f}","dragon_breath{power:0.75f}",
                "dust{color:1193046,scale:1.25f}","dust_color_transition{from_color:255,to_color:11189196,scale:2.5f}",
                "effect","instant_effect{color:"+Integer.toString(0x80224466)+",power:0.75f}"));
        for(String color:List.of("entity_effect","tinted_leaves","flash"))
            nativeInputs.add(color+"{color:"+Integer.toString(0xaa2266ff)+"}");
        nativeInputs.addAll(List.of("vibration{destination:{type:block,pos:[I;-8,-4,19]},arrival_in_ticks:101}",
                "trail{target:[10.125,73.75,-11.5],color:10061943,duration:47}","shriek{delay:130}",
                "sculk_charge{roll:-0.25f}","current_down{radius:0.5f}","bubble_column_up{pop_chance:0.25f}"));
        try(var reader=new java.io.BufferedReader(new java.io.InputStreamReader(
                java.util.Objects.requireNonNull(StockParticleCommandTest.class.getResourceAsStream("/wire/particles-779.hex")),
                java.nio.charset.StandardCharsets.US_ASCII))) {
            var nativeBodies=reader.lines().map(java.util.HexFormat.of()::parseHex).toList();
            assert nativeBodies.size()==27&&nativeInputs.size()==26;
            for(int i=0;i<nativeInputs.size();i++) {
                var old=PlayParticlePackets.decode(nativeBodies.get(i));
                var converted=StockParticleArguments.decode(nativeInputs.get(i));
                var packet=new Update(converted,old.overrideLimiter(),old.alwaysShow(),old.x(),old.y(),old.z(),
                        old.xDist(),old.yDist(),old.zDist(),old.xMaxSpeed(),old.yMaxSpeed(),old.zMaxSpeed(),
                        old.count(),old.randomization());
                assert java.util.Arrays.equals(packet.encode(),nativeBodies.get(i)):nativeInputs.get(i)+" "+converted+" != "+old.particle();
            }
        }

        String over="minecraft:overworld";
        var a=player(1,0,over);var b=player(2,31,over);var c=player(3,32,over);
        var d=player(4,100,over);var e=player(5,1,"minecraft:the_nether");
        var viewers=List.of(a,b,c,d,e);var access=new Access();
        assert StockParticleCommand.execute("particle dust{color:[0.125,0.25,0.75],scale:3.0} 0 64 0 1 2 3 0.5 7 normal",
                2,true,a,viewers,access).isPresent();
        assert access.recipients.getFirst().equals(List.of(a.id(),b.id()));
        var update=PlayParticlePackets.decode(access.packets.getFirst());
        assert update.equals(new Update(dust,false,false,.5,64,.5,1,2,3,.5f,.5f,.5f,7,Randomization.DEFAULT)):update;
        assert StockParticleCommand.execute("particle smoke ~ ~ ~ 0 0 0 0 1 force @a",2,true,a,viewers,access).isPresent();
        assert access.recipients.getLast().equals(List.of(a.id(),b.id(),c.id(),d.id()));
        assert StockParticleCommand.execute("particle smoke",0,true,a,viewers,access).isEmpty();
        assert access.packets.size()==2;
        // Select a resource completion, then use the completed command through
        // the actual owner/packet path rather than only exercising a registry name.
        String partial="/particle smoke";
        var completion=calcite.command.StockScalarSuggestions.suggestions(
                new PlayCommandSuggestions.Request(25,partial),2).orElseThrow();
        assert completion.suggestions().contains("minecraft:smoke");
        String completed=partial.substring(1,completion.start())+"minecraft:smoke";
        assert StockParticleCommand.execute(completed,2,true,a,viewers,access).isPresent();
        assert access.packets.size()==3;
        assert PlayParticlePackets.decode(access.packets.getLast()).particle().type()==Type.SMOKE;
        var tree=StockCommandTree.player(2);
        assert tree.nodes().get(tree.root()).children().stream().map(tree.nodes()::get)
                .anyMatch(node->node.kind() instanceof CommandTreePacket.Literal literal&&literal.name().equals("particle"));
        var argument=tree.nodes().stream().map(CommandTreePacket.Node::kind)
                .filter(k->k instanceof CommandTreePacket.Argument p&&p.parser()==40).count();
        assert argument==1:argument;
        assert CommandTreePacket.read(CommandTreePacket.write(tree)).nodes().size()==tree.nodes().size();
    }
}
