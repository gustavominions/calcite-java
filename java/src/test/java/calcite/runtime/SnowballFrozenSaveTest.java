package calcite.runtime;

import calcite.game.*;
import calcite.wire.*;
import calcite.wire.NbtCodec.*;
import calcite.wire.ScalarItemStacks.Stack;
import calcite.world.*;
import java.io.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** #1597: native loaded ThrownItem raw frozen metadata versus positive-only Body NBT. */
public final class SnowballFrozenSaveTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final Vec3 ZERO=new Vec3(0,0,0),VIEWER=new Vec3(8,64,8);
    private static final Stack SNOWBALL=new Stack(StockItemData.id("minecraft:snowball"),1,List.of());
    private record Case(Tag raw,int frozen){}
    private static final List<Case> CASES=List.of(new Case(null,0),new Case(new IntTag(0),0),new Case(new IntTag(-5),-5),
            new Case(new IntTag(7),7),new Case(new ByteTag((byte)127),127),new Case(new ShortTag((short)-16),-16),
            new Case(new LongTag(4294967303L),7),new Case(new LongTag(4294967291L),-5),new Case(new FloatTag(2.9F),2),
            new Case(new FloatTag(-.2F),-1),new Case(new DoubleTag(2147483648.0),Integer.MAX_VALUE),
            new Case(new DoubleTag(-2147483649.0),Integer.MIN_VALUE),new Case(new DoubleTag(Double.NaN),0),
            new Case(new StringTag("50"),0),new Case(new IntTag(400),400),new Case(new DoubleTag(Double.POSITIVE_INFINITY),Integer.MAX_VALUE),
            new Case(new IntTag(Integer.MIN_VALUE),Integer.MIN_VALUE),new Case(new FloatTag(Float.NEGATIVE_INFINITY),Integer.MIN_VALUE));
    private static final class Level implements LiveItemEntities.World,ExperienceOrb.World {
        public boolean available(ChunkPos c){return c.equals(COL);}
        public LiveItemEntities.Move move(Vec3 p,Vec3 v){return new LiveItemEntities.Move(p,v,false);}
        public LiveItemEntities.Fluid fluid(Vec3 p){return LiveItemEntities.Fluid.NONE;}
        public double groundFriction(Vec3 p){return .6;}
        public int minY(){return -64;}
        public List<BodyKinematics.Contact> blocks(Aabb a){return List.of();}
    }
    private static UUID uuid(int i){return new UUID(44,i+1);}
    private static ListTag vec(Vec3 p){return new ListTag(6,List.of(new DoubleTag(p.x()),new DoubleTag(p.y()),new DoubleTag(p.z())));}
    private static void eq(Object a,Object b){if(!Objects.equals(a,b))throw new AssertionError(a+" != "+b);}
    private static CompoundTag saved(int i,Case c)throws Exception{
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:snowball"));f.put("UUID",LiveItemEntities.uuidTag(uuid(i)));
        f.put("Pos",vec(new Vec3(2.5+(i%6)*2,65.5,2.5+(i/6)*2)));f.put("Motion",vec(ZERO));f.put("Item",StockItemData.toSavedPlay(SNOWBALL));
        if((i&1)==1)f.put("NoGravity",new ByteTag((byte)1));if(c.raw!=null)f.put("TicksFrozen",c.raw);return new CompoundTag(f);
    }
    private static byte[] expected(int entity,boolean gravity,int frozen)throws Exception{
        // Native EntityData.pack_non_default uses increasing slots, then the thrown stack at 8.
        int id=PacketRegistry.id(MinecraftProtocol.State.PLAY,PacketRegistry.Direction.CLIENTBOUND,"set_entity_data");
        var w=new PacketWriter().varInt(id).varInt(entity);
        if(gravity)w.u8(5).varInt(8).bool(true);
        if(frozen!=0)w.u8(7).varInt(1).varInt(frozen);
        w.u8(8).varInt(7);ScalarItemStacks.builtin().stockMapCodec().write(w,SNOWBALL);
        return w.u8(255).toByteArray();
    }
    private static String pairing(LiveItemEntities owner,boolean reopened)throws Exception{
        var tracker=new LiveSnowballTracker(1);var views=owner.snowballViews();
        var frames=tracker.refresh(views,owner.snowballBursts(),VIEWER,c->true);eq(frames.size(),CASES.size()*2);
        var md=MessageDigest.getInstance("SHA-256");int bytes=0;
        for(int k=0;k<views.size();k++){
            var view=views.get(k);int i=(int)view.uuid().getLeastSignificantBits()-1;
            int frozen=CASES.get(i).frozen;if(reopened)frozen=Math.max(0,frozen);
            var body=frames.get(k*2+1);var expected=expected(view.entity(),(i&1)==1,frozen);
            if(!Arrays.equals(body,expected))throw new AssertionError("native initial metadata mismatch for "+i+": "+HexFormat.of().formatHex(body)+" vs "+HexFormat.of().formatHex(expected));
            var decoded=PlayEntityMetadata.read(body);eq(decoded.entity(),view.entity());
            var fields=new ArrayList<PlayEntityMetadata.Field>();if((i&1)==1)fields.add(new PlayEntityMetadata.Field(5,new PlayEntityMetadata.Flag(true)));
            if(frozen!=0)fields.add(new PlayEntityMetadata.Field(7,new PlayEntityMetadata.IntegerField(1,frozen)));
            fields.add(new PlayEntityMetadata.Field(8,new PlayEntityMetadata.ItemStack(SNOWBALL)));eq(decoded.fields(),fields);
            md.update(body);bytes+=body.length;
        }
        eq(tracker.refresh(views,owner.snowballBursts(),VIEWER,c->true),List.of());
        return bytes+" bytes SHA-256 "+HexFormat.of().formatHex(md.digest());
    }
    public static void main(String[] args)throws Exception{
        var root=Files.createTempDirectory("snowball-frozen");
        try{
            var rows=new ArrayList<CompoundTag>();for(int i=0;i<CASES.size();i++)rows.add(saved(i,CASES.get(i)));
            var store=new ItemEntityAnvil(root);store.initializeIfAbsent(COL,rows,0,()->{});
            var ids=new AtomicInteger();var owner=new LiveItemEntities(new Level(),store,ids::incrementAndGet,UUID::randomUUID);
            owner.activate(COL);eq(owner.snowballViews().size(),CASES.size());String before=pairing(owner,false);
            owner.tick(List.of(COL),1,2);owner.flush(1,()->{});var persisted=store.read(COL).entities();eq(persisted.size(),CASES.size());
            for(var row:persisted){int i=(int)LiveItemEntities.uuid(row.children().get("UUID")).getLeastSignificantBits()-1;int frozen=CASES.get(i).frozen;
                eq(row.children().get("TicksFrozen"),frozen>0?new IntTag(frozen):null);}
            eq(pairing(owner,false),before); // negative synced value survives until a real load/new freeze movement
            owner.unload(COL);owner.activate(COL);String after=pairing(owner,true);
            owner.flush(2,()->{});eq(store.read(COL).entities(),persisted);
            System.out.println(CASES.size()+" physical Anvil snowball cases, initial metadata "+before+", reopen "+after);
        }finally{try(var paths=Files.walk(root)){for(var p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}}
    }
}
