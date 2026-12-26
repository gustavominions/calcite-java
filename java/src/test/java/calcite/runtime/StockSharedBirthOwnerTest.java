package calcite.runtime;

import calcite.game.*;
import calcite.world.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import java.nio.file.*;
import java.util.*;

public final class StockSharedBirthOwnerTest {
    static final ChunkPos COL=new ChunkPos(0,0);
    static final Vec3 AT=new Vec3(4.5,65.5,8.5),ZERO=new Vec3(0,0,0);
    static final UUID PLAYER=new UUID(123,456);
    static final long BASE=0x379352911759L,INITIAL=0x3456789abcdefL,NOW=1511;
    private static final StringBuilder TRACE=new StringBuilder();
    private static void line(String value){TRACE.append(value).append('\n');}
    static final String[] TYPES={"item","experience_orb","firework_rocket","snowball","cow","small_fireball"};
    static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    static class Air implements LiveItemEntities.World,ExperienceOrb.World{
        public boolean available(ChunkPos p){return p.equals(COL);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,false);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb a){return List.of();}
    }
    static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    static CompoundTag stack(String name)throws Exception{return Objects.requireNonNull(StockItemData.toSavedPlay(new Stack(StockItemData.id("minecraft:"+name),1,List.of())));}
    static CompoundTag row(int lane,int type)throws Exception{
        var f=new LinkedHashMap<String,Tag>();
        f.put("id",new StringTag("minecraft:"+TYPES[type]));f.put("UUID",LiveItemEntities.uuidTag(new UUID(700+lane,type+1)));
        f.put("Pos",vec(AT));f.put("Motion",vec(ZERO));f.put("Rotation",new ResidentRotation(17,-11).save());
        switch(type){
            case 0->f.put("Item",stack("apple"));
            case 1->f.put("Value",new ShortTag((short)3));
            case 2->{f.put("FireworksItem",stack("firework_rocket"));f.put("Life",new IntTag(0));f.put("LifeTime",new IntTag(30));}
            case 3->f.put("Item",stack("snowball"));
            default->{}
        }
        return new CompoundTag(f);
    }
    static LiveItemEntities loaded(Path dir,int lane,boolean reverse,StockEntityIds ids,RegionCounters.Seeds seeds)throws Exception {
        var rows=new ArrayList<CompoundTag>();for(int j=0;j<6;j++)rows.add(row(lane,reverse?5-j:j));
        var store=new ItemEntityAnvil(dir);store.initializeIfAbsent(COL,rows,0,()->{});
        var owner=new LiveItemEntities(new Air(),store,ids,()->{throw new AssertionError("fallback UUID");});
        owner.bindBodySeeds(seeds,()->NOW);owner.activate(COL);eq(store.read(COL).entities(),rows);return owner;
    }
    static String f(float v){return Integer.toUnsignedString(Float.floatToRawIntBits(v));}
    static String d(double v){return Long.toUnsignedString(Double.doubleToRawLongBits(v));}
    static void emit(int mode,int step,int type,int id,UUID u,long raw,float yaw,float pitch,Vec3 v){
        line(mode+":"+step+":"+type+":"+id+":"+u.getMostSignificantBits()+":"+u.getLeastSignificantBits()+":"+raw+":"+f(yaw)+":"+f(pitch)+":"+d(v.x())+":"+d(v.y())+":"+d(v.z()));
    }
    static int printOwner(int mode,int step,int lane,boolean reversed,LiveItemEntities owner,int last){
        eq(owner.pluginEntities(p->true).size(),6);
        for(int k=0;k<6;k++){
            int t=reversed?5-k:k,id=++last;var u=new UUID(700+lane,t+1);
            var e=owner.entityState(id).orElseThrow();eq(e.uuid(),u);eq(e.type(),"minecraft:"+TYPES[t]);
            eq(e.position(),AT);eq(e.velocity(),ZERO);eq(e.yaw(),17F);eq(e.pitch(),-11F);
            emit(mode,step,t,id,u,owner.bodyRandomState(u).orElseThrow().seed(),e.yaw(),e.pitch(),e.velocity());
        }
        return last;
    }
    static int join(int mode,int step,StockEntityIds ids,RegionCounters.Seeds seeds,OptionalInt carried)throws Exception{
        var level=new PlayerPlacementTest.Fixture();level.full=level.entities=true;
        var saved=new CompoundTag(Map.of("Pos",vec(AT),"Rotation",new ListTag(5,List.of(new FloatTag(Float.NaN),new FloatTag(Float.NaN)))));
        var p=PlayerPlacement.begin(PLAYER,new PlayerPlacement.Settings(calcite.wire.PlayJoinPackets.GameMode.SURVIVAL,false,0),
                level,id->saved,()->{throw new AssertionError("spawn search");},seeds);
        eq(p.tick(),PlayerPlacement.State.READY);var joined=p.commit(ids,carried,NOW);eq(joined.player(),PLAYER);
        line(mode+":"+step+":player:"+joined.entityId()+":"+f(joined.rotation().yaw())+":"+f(joined.rotation().pitch()));
        return joined.entityId();
    }
    static void run(Path root,int mode)throws Exception{
        var ids=new StockEntityIds();var seeds=new RegionCounters.Seeds(mode==0?BASE:null,mode==2?0:INITIAL);
        var a=loaded(root.resolve("a"),0,false,ids,seeds);int last=printOwner(mode,0,0,false,a,0);
        int joined=join(mode,1,ids,seeds,OptionalInt.empty());eq(joined,++last);
        var b=loaded(root.resolve("b"),1,true,ids,seeds);last=printOwner(mode,2,1,true,b,last);
        eq(join(mode,3,ids,seeds,OptionalInt.of(joined)),joined);
        a.unload(COL);a.activate(COL);last=printOwner(mode,4,0,false,a,last);
        var shot=new LiveBlazeFireballs(new Air(),ids,()->{throw new AssertionError("fallback fireball UUID");},new HashSet<>(),null);
        shot.bindBodySeeds(id->seeds.take(id,NOW));shot.launch(joined,PLAYER,AT,new Vec3(.3,-.7,-.2),23,41,false);
        var v=shot.views().getFirst();eq(v.entity(),++last);
        emit(mode,5,5,v.entity(),v.uuid(),shot.bodyRandomState(v.uuid()).orElseThrow().seed(),v.yaw(),v.pitch(),v.velocity());
        var rows=shot.save(COL);eq(rows.size(),1);
        if(rows.getFirst().children().containsKey("RandomSeed")||rows.getFirst().children().containsKey("BodyRandom"))throw new AssertionError("non-native state tag");
        var persisted=new ItemEntityAnvil(root.resolve("shot"));persisted.initializeIfAbsent(COL,rows,0,()->{});
        var reload=new LiveItemEntities(new Air(),persisted,ids,()->{throw new AssertionError("fallback UUID");});
        reload.bindBodySeeds(seeds,()->NOW);reload.activate(COL);
        var re=reload.blazeFireballViews().getFirst();eq(re.entity(),++last);eq(re.uuid(),v.uuid());
        eq(re.position(),v.position());eq(re.velocity(),v.velocity());eq(re.yaw(),v.yaw());eq(re.pitch(),v.pitch());
        emit(mode,6,5,re.entity(),re.uuid(),reload.bodyRandomState(re.uuid()).orElseThrow().seed(),re.yaw(),re.pitch(),re.velocity());
        eq(persisted.read(COL).entities(),rows);int terminal=ids.getAsInt();eq(terminal,last+1);
        line(mode+":terminal:"+terminal+":"+seeds.snapshot().next());
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("shared-birth");
        try{for(int m=0;m<3;m++)run(root.resolve("m"+m),m);}
        finally{try(var list=Files.walk(root)){for(var p:list.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
        String text=TRACE.toString();
        if(args.length==1&&args[0].equals("--witness")){System.out.print(text);return;}
        String sha=HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        eq(sha,"d9bfaae36e3e8f3925644143843fc22c72c3e77ca16c955d263e398fb962e7c6");
        System.out.println("69 native ordered birth rows exact: "+sha);
    }
}
