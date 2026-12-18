package calcite.wire;

import calcite.runtime.JoinWirePrefix;
import calcite.runtime.PinnedJoinWire;
import calcite.runtime.PlayDimensionTransition;
import calcite.world.BlockPos;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import static calcite.runtime.PlayDimensionTransition.*;
import static calcite.wire.MinecraftProtocol.State.PLAY;
import static calcite.wire.PacketRegistry.Direction.CLIENTBOUND;

public final class PlayDimensionTransitionTest {
    private static final String OVERWORLD="minecraft:overworld",DEEP="fixture:deep";
    private static final List<JoinWirePrefix.Dimension> RESOLVED=List.of(
            new JoinWirePrefix.Dimension(OVERWORLD,0,63,PlayJoinPackets.Difficulty.NORMAL,true,false),
            new JoinWirePrefix.Dimension(DEEP,3,32,PlayJoinPackets.Difficulty.HARD,false,false),
            new JoinWirePrefix.Dimension("minecraft:the_end",2,0,PlayJoinPackets.Difficulty.EASY,false,true));
    private static final List<PinnedJoinWire.NamedDimension> CATALOGUE=List.of(
            new PinnedJoinWire.NamedDimension(OVERWORLD,"overworld",63,PlayJoinPackets.Difficulty.NORMAL,true,false),
            new PinnedJoinWire.NamedDimension(DEEP,"the_nether",32,PlayJoinPackets.Difficulty.HARD,false,false),
            new PinnedJoinWire.NamedDimension("minecraft:the_end","the_end",0,PlayJoinPackets.Difficulty.EASY,false,true));
    private static final List<PinnedJoinWire.NamedClock> CLOCKS=List.of(
            new PinnedJoinWire.NamedClock("overworld",6000,.25f,1),
            new PinnedJoinWire.NamedClock("the_end",4096,.5f,0));
    private static final Player ACTOR=new Player(217,PlayJoinPackets.GameMode.CREATIVE,Optional.of(PlayJoinPackets.GameMode.ADVENTURE),
            Optional.of(new PlayJoinPackets.GlobalPos(OVERWORLD,new BlockPos(-13,64,17))),25,2,
            PlayJoinPackets.Abilities.of(PlayJoinPackets.GameMode.CREATIVE),5);
    private static final Teleport MOVE=new Teleport(20,-17.5,70.25,33.5,120,-25);
    private static final List<ActiveEffect> EFFECTS=List.of(new ActiveEffect(0,2,-1,true,false,true),
            new ActiveEffect(9,0,300,false,true,false));
    private static final List<String> ORDER=List.of("player_position","respawn","change_difficulty","entity_event","commands",
            "remove_entities","remove_entities","player_position","set_chunk_cache_center","player_abilities","initialize_border",
            "set_time","set_default_spawn_position","game_event","ticking_state","ticking_step","container_set_content","set_held_slot",
            "update_mob_effect","update_mob_effect","post_effects","remove_mob_effect");

    private static View view(PlayLevelInfoPackets.Time time,Optional<Rain> weather,List<Integer> old,List<ActiveEffect> effects){
        var level=new Level(new PlayLevelInfoPackets.Border(0,0,59999968,59999968,0,29999984,5,300),time,
                new PlayLevelInfoPackets.Spawn(new PlayJoinPackets.GlobalPos(OVERWORLD,new BlockPos(12,65,15)),90,0),
                weather,new PlayLevelInfoPackets.TickingState(20,true),300);
        var commands=new CommandTreePacket.Tree(List.of(new CommandTreePacket.Node(new CommandTreePacket.Root(),false,false,List.of(),OptionalInt.empty())),0);
        var inventory=new PlayLevelInfoPackets.Content(0,17,Collections.nCopies(46,PlayLevelInfoPackets.Stack.empty()),PlayLevelInfoPackets.Stack.empty());
        return new View(commands,old,level,inventory,effects,List.of("minecraft:desaturate"));
    }
    private static View resolvedView(Optional<Rain> rain,List<Integer> old,List<ActiveEffect> effects){
        return view(new PlayLevelInfoPackets.Time(2048,List.of(new PlayLevelInfoPackets.Clock(0,6000,.25f,1),
                new PlayLevelInfoPackets.Clock(1,4096,.5f,0))),rain,old,effects);
    }
    private static Plan plan(PinnedVanillaRegistrySnapshot snapshot)throws Exception{
        if(snapshot==null)return ordinary(RESOLVED,OVERWORLD,DEEP,true,ACTOR,MOVE,resolvedView(Optional.empty(),List.of(404,300),EFFECTS));
        var time=PinnedJoinWire.time(snapshot,2048,CLOCKS);
        return pinned(snapshot,CATALOGUE,OVERWORLD,DEEP,true,ACTOR,MOVE,view(time,Optional.empty(),List.of(404,300),EFFECTS));
    }
    static List<byte[]> fixture(PinnedVanillaRegistrySnapshot snapshot)throws Exception{
        var out=new ArrayList<>(withinDimension(new Teleport(19,5.5,65,-3.25,-45,0)).packets());
        var p=plan(snapshot);
        check(p.beforeTeleport().size()==6&&p.fromTeleport().size()==14,"distinct owner boundaries");
        out.addAll(p.packets());
        out.add(PlayMobEffectPackets.write(new PlayMobEffectPackets.Remove(217,0)));
        return List.copyOf(out);
    }

    public static void main(String[] args)throws Exception{
        List<byte[]> nativeBodies;
        try(var r=new BufferedReader(new InputStreamReader(Objects.requireNonNull(PlayDimensionTransitionTest.class
                .getResourceAsStream("/wire/dimension-travel-779.hex")),StandardCharsets.US_ASCII))){
            nativeBodies=r.lines().map(HexFormat.of()::parseHex).toList();
        }
        var data=fixture(null);exact(data,nativeBodies);
        for(int i=0;i<ORDER.size();i++)eq(name(data.get(i)),ORDER.get(i));
        var spawn=PlayRespawnPackets.readRespawn(data.get(1));
        eq(spawn.spawn().dimension(),DEEP);eq(spawn.spawn().dimensionType(),3);eq(spawn.spawn().seaLevel(),32);
        check(spawn.spawn().flat()&&spawn.keepsEntityData()&&spawn.keepsAttributeModifiers(),"Overworld flat flag and dimension keep bits");
        check(spawn.spawn().lastDeath().orElseThrow().dimension().equals(OVERWORLD),"last death in distinct dimension allowed");
        eq(PlayLevelInfoPackets.readSpawn(data.get(12)).pos().dimension(),OVERWORLD);
        eq(PlayWorldPackets.readChunkCenter(data.get(8)),new PlayWorldPackets.ChunkCenter(-2,2));
        eq(PlayJoinBootstrap.readPosition(data.get(7)).relativeFlags(),0);
        eq(PlayJoinBootstrap.readEntityEvent(data.get(3)),new PlayJoinBootstrap.EntityEvent(217,(byte)26));
        eq(PlayEntityPackets.read(data.get(5)),new PlayEntityPackets.Remove(List.of(404)));
        eq(PlayEntityPackets.read(data.get(6)),new PlayEntityPackets.Remove(List.of(300)));
        var firstEffect=PlayMobEffectPackets.readUpdate(data.get(18));
        check(firstEffect.entity()==217&&firstEffect.duration()==-1&&firstEffect.ambient()&&firstEffect.icon()
                &&!firstEffect.particles()&&!firstEffect.blend(),"already active infinite effect has icon/no blend");
        eq(PlayMobEffectPackets.readRemove(data.getLast()),new PlayMobEffectPackets.Remove(217,0));
        for(int i=0;i<data.get(18).length;i++){
            byte[] truncated=Arrays.copyOf(data.get(18),i);
            denied(()->PlayMobEffectPackets.readUpdate(truncated));
        }
        denied(()->PlayMobEffectPackets.readRemove(Arrays.copyOf(data.getLast(),data.getLast().length+1)));
        denied(()->PlayMobEffectPackets.write(new PlayMobEffectPackets.Remove(217,-1)));

        var wet=ordinary(RESOLVED,OVERWORLD,DEEP,true,ACTOR,MOVE,resolvedView(Optional.of(new Rain(.75f,.5f)),List.of(),List.of()));
        var events=new ArrayList<PlayLevelInfoPackets.GameEvent>();
        for(var b:wet.fromTeleport())if(name(b).equals("game_event"))events.add(PlayLevelInfoPackets.readGameEvent(b));
        eq(events,List.of(new PlayLevelInfoPackets.GameEvent(1,0),new PlayLevelInfoPackets.GameEvent(7,.75f),
                new PlayLevelInfoPackets.GameEvent(8,.5f),new PlayLevelInfoPackets.GameEvent(13,0)));
        var view=resolvedView(Optional.empty(),List.of(),EFFECTS);
        denied(()->ordinary(RESOLVED,"overworld","overworld",true,ACTOR,MOVE,view));
        denied(()->ordinary(RESOLVED,"overworld","the_end",true,ACTOR,MOVE,view));
        denied(()->ordinary(RESOLVED,"overworld","fixture:missing",true,ACTOR,MOVE,view));
        var duplicate=new ArrayList<>(RESOLVED);duplicate.add(RESOLVED.getFirst());
        denied(()->ordinary(duplicate,OVERWORLD,DEEP,true,ACTOR,MOVE,view));
        denied(()->ordinary(RESOLVED,OVERWORLD,DEEP,true,ACTOR,MOVE,resolvedView(Optional.empty(),List.of(217),EFFECTS)));
        denied(()->ordinary(RESOLVED,OVERWORLD,DEEP,true,ACTOR,MOVE,resolvedView(Optional.empty(),List.of(),List.of(EFFECTS.getFirst(),EFFECTS.getFirst()))));

        var boundary=new WaypointBoundary(PlayWaypointPacketsTest.removedLinks(),PlayWaypointPacketsTest.ownedLinks());
        var extended=ordinary(RESOLVED,OVERWORLD,DEEP,true,ACTOR,MOVE,
                resolvedView(Optional.empty(),List.of(404,300),EFFECTS),boundary);
        var waypointBytes=PlayWaypointPacketsTest.fixture();
        eq(extended.beforeTeleport().size(),9);eq(extended.fromTeleport().size(),17);
        for(int i=0;i<3;i++){
            check(Arrays.equals(extended.beforeTeleport().get(6+i),waypointBytes.get(7+i)),"old waypoint removal follows old entities");
            check(Arrays.equals(extended.fromTeleport().get(2+i),waypointBytes.get(i)),"new waypoint track follows cache center");
        }
        eq(name(extended.beforeTeleport().get(5)),"remove_entities");
        eq(name(extended.fromTeleport().get(0)),"player_position");eq(name(extended.fromTeleport().get(1)),"set_chunk_cache_center");
        eq(name(extended.fromTeleport().get(5)),"player_abilities");
        var badNew=new WaypointBoundary(List.of(),List.of(PlayWaypointPackets.Waypoint.untrack(boundary.oldLinks().getFirst())));
        denied(()->ordinary(RESOLVED,OVERWORLD,DEEP,true,ACTOR,MOVE,view,badNew));
        var badOld=new WaypointBoundary(List.of(boundary.oldLinks().getFirst(),boundary.oldLinks().getFirst()),List.of());
        denied(()->ordinary(RESOLVED,OVERWORLD,DEEP,true,ACTOR,MOVE,view,badOld));

        String local=System.getenv("CALCITE_TEST_REGISTRY_SNAPSHOT");
        if(local!=null){
            var actual=PinnedVanillaRegistrySnapshot.load(Path.of(local));
            exact(fixture(actual),nativeBodies);
            var wrong=new ArrayList<>(CATALOGUE);wrong.add(new PinnedJoinWire.NamedDimension("fixture:bad","fixture:wrong",63,
                    PlayJoinPackets.Difficulty.EASY,false,false));
            denied(()->pinned(actual,wrong,OVERWORLD,"fixture:bad",true,ACTOR,MOVE,view));
            System.out.println("Dimension travel: resolved actual pinned destination instance/type and clocks");
        }
        System.out.println("Dimension travel: 22 exact native bodies, departure/arrival order, weather/effect gates");
    }
    private static String name(byte[] body)throws ProtocolException {
        return PacketRegistry.name(PLAY,CLIENTBOUND,new PacketReader(body).varInt());
    }
    private static void exact(List<byte[]> java,List<byte[]> nativeBodies){
        eq(java.size(),22);eq(nativeBodies.size(),java.size());
        for(int i=0;i<java.size();i++)
            check(Arrays.equals(java.get(i),nativeBodies.get(i)),"wire mismatch at "+i+" "
                    +HexFormat.of().formatHex(java.get(i))+" vs "+HexFormat.of().formatHex(nativeBodies.get(i)));
    }
    @FunctionalInterface private interface Try { void run()throws Exception; }
    private static void denied(Try x)throws Exception{
        try{x.run();}catch(ProtocolException expected){return;}
        throw new AssertionError("invalid control state accepted");
    }
    private static void check(boolean cond,String why){if(!cond)throw new AssertionError(why);}
    private static void eq(Object a,Object b){check(Objects.equals(a,b),a+" != "+b);}
}
