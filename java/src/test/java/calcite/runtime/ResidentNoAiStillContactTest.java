package calcite.runtime;

import calcite.game.*;
import calcite.game.BlockPos;
import calcite.wire.NbtCodec.*;
import calcite.world.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** CAL-3242: real stationary NoAI living residents still process native whole-cell contacts. */
public final class ResidentNoAiStillContactTest {
    private static final ChunkPos COL=new ChunkPos(0,0);
    private static final UUID BODY=new UUID(3242,1);
    private static final Vec3 ZERO=new Vec3(0,0,0),ONES=new Vec3(1,1,1);
    private static final String[] TYPES={"cow","mooshroom","pig","sheep","chicken","zombie","blaze"};
    private static final float[] WIDTH={.9F,.9F,.9F,.9F,.4F,.6F,.6F};
    private static final float[] HEIGHT={1.4F,1.4F,.9F,1.3F,.7F,1.95F,1.8F};
    private static final String[] STATES={"air","ladder","vine","scaffolding","weeping_vines","weeping_vines_plant",
            "twisting_vines","twisting_vines_plant","cave_vines","cave_vines_plant","cobweb",
            "sweet_berry_bush[age=0]","sweet_berry_bush[age=1]","sweet_berry_bush[age=2]","sweet_berry_bush[age=3]"};
    private static final VanillaWorldRegistries REG=VanillaWorldRegistries.v26_4_1();
    private static void eq(Object got,Object want,String why){if(!Objects.equals(got,want))throw new AssertionError(why+": "+got+" != "+want);}
    private static void raw(double got,double want,String why){eq(Double.doubleToRawLongBits(got),Double.doubleToRawLongBits(want),why);}
    private static int state(String name){
        int b=name.indexOf('[');if(b<0)return REG.blockStates().decode(new StringTag("minecraft:"+name));
        var props=new LinkedHashMap<String,Tag>();
        for(var pair:name.substring(b+1,name.length()-1).split(",")){var f=pair.split("=");props.put(f[0],new StringTag(f[1]));}
        return REG.blockStates().decode(new CompoundTag(Map.of("id",new StringTag("minecraft:"+name.substring(0,b)),"properties",new CompoundTag(props))));
    }
    private static Vec3 feet(int species,int geometry){
        return new Vec3(geometry==1?7.95:geometry==3?8.0-(double)(WIDTH[species]/2F):8.5,64.2,8.5);
    }
    private static ListTag vec(Vec3 v){return new ListTag(6,List.of(new DoubleTag(v.x()),new DoubleTag(v.y()),new DoubleTag(v.z())));}
    private static CompoundTag row(int species,Vec3 p,boolean noGravity,boolean ground){
        var f=new LinkedHashMap<String,Tag>();f.put("id",new StringTag("minecraft:"+TYPES[species]));f.put("UUID",LiveItemEntities.uuidTag(BODY));
        f.put("Pos",vec(p));f.put("Motion",vec(ZERO));f.put("Health",new FloatTag(4));
        f.put("NoAI",new ByteTag((byte)1));f.put("NoGravity",new ByteTag((byte)(noGravity?1:0)));
        f.put("OnGround",new ByteTag((byte)(ground?1:0)));f.put("fall_distance",new DoubleTag(7.5));
        f.put("PersistenceRequired",new ByteTag((byte)1));if(species==4)f.put("EggLayTime",new IntTag(5000));
        return new CompoundTag(f);
    }
    private static LiveItemPhysics physics(TicketedStockLevel level)throws Exception{
        var shapes=MovementShapeCatalog.builtin();var play=new LivePlayWorld(level,true,e->{throw new AssertionError("unexpected terrain mutation");});
        var fluid=new LiveFluidWorld(play,shapes,new LiveFluidWorld.Effects(){
            public void destroyWithDrops(BlockPos p,int n){throw new AssertionError();}
            public void event(BlockPos p,int id,int data){throw new AssertionError();}
            public void sound(BlockPos p,String id){throw new AssertionError();}
            public void blockChanged(BlockPos p){throw new AssertionError();}
        },new Random(1),1,2,false,true,true);
        var p=new LiveItemPhysics(level,shapes,-64,320,play,false,true);
        p.residentFluids(new LiveFluidCurrents(play,fluid));return p;
    }
    private static LiveItemEntities open(LiveItemPhysics physics,ItemEntityAnvil disk)throws Exception{
        var o=new LiveItemEntities(physics,disk,new StockEntityIds(),UUID::randomUUID);o.bindBodySeeds(new RegionCounters.Seeds(3242L,0),()->0L);o.activate(COL);return o;
    }
    private static LiveResidentMobs.Target target(LiveItemEntities o){
        return o.mobTarget(o.mobViews().stream().filter(v->BODY.equals(v.uuid())).findFirst().orElseThrow().entity()).orElseThrow();
    }
    private static Map<String,Tag> saved(ItemEntityAnvil disk)throws IOException{
        return disk.read(COL).entities().stream().filter(t->BODY.equals(LiveItemEntities.uuid(t.children().get("UUID")))).findFirst().orElseThrow().children();
    }
    private static double bits(String s){return Double.longBitsToDouble(Long.parseUnsignedLong(s));}
    private static void verify(LiveItemEntities o,ItemEntityAnvil disk,Vec3 feet,double fall,boolean ground,String label)throws Exception{
        var m=o.mobViews().stream().filter(v->BODY.equals(v.uuid())).findFirst().orElseThrow();
        eq(m.position(),feet,label+" no move");eq(m.velocity(),ZERO,label+" no forced velocity");eq(m.ground(),ground,label+" existing ground");
        eq(m.health(),4f,label+" no berry damage");var f=saved(disk);
        raw(((DoubleTag)f.get("fall_distance")).value(),fall,label+" physical fall");
        eq(f.get("Motion"),vec(ZERO),label+" physical velocity");eq(f.get("Pos"),vec(feet),label+" physical position");
        eq(f.containsKey("stuck"),false,label+" native transient not saved");eq(o.views().size(),0,label+" no item effects");
    }
    private static void scene(TicketedStockLevel level,LiveItemPhysics p,Path dir,int species,int kind,int geometry,String[] f)throws Exception{
        var feet=feet(species,geometry);String label=TYPES[species]+"/"+STATES[kind]+"/"+geometry;
        var blocks=level.editable(COL).orElseThrow().world();
        int y=geometry==2?65:64;blocks.setBlock(8,y,8,state(STATES[kind]));
        // Adjacent inert support is legitimate, but never inside the body.
        blocks.setBlock(9,y,8,state("stone"));
        try{
            var disk=new ItemEntityAnvil(dir);disk.initializeIfAbsent(COL,List.of(row(species,feet,(kind%2)==0,false)),0,()->{});
            var o=open(p,disk);var t=target(o);
            var receipt=p.stillDryResidentContact(t.box(),feet,WIDTH[species],HEIGHT[species],7.5);
            eq(receipt!=null,true,label+" held stationary witness");
            double fall=bits(f[3]);raw(receipt.fall().pendingDistance(),fall,label+" native fall");
            eq(receipt.fall().landedDistance().isEmpty(),true,label+" no landing");
            var expected=new Vec3(bits(f[4]),bits(f[5]),bits(f[6]));
            if(expected.equals(ZERO))eq(receipt.stuck(),LiveItemEntities.ResidentStuck.NONE,label+" no sticky");
            else eq(receipt.stuck().scale(ONES),expected,label+" native sticky multiplier");
            long before=p.stillOwnerTerrainUses();
            o.tick(List.of(COL),1,2);o.flush(1,()->{});verify(o,disk,feet,fall,false,label+" contact");
            eq(p.stillOwnerTerrainUses(),before+1,label+" actual immutable cut consumed");
            blocks.setBlock(8,y,8,0);
            o.tick(List.of(COL),2,2);o.flush(2,()->{});verify(o,disk,feet,fall,false,label+" after block gone");
            if(kind==14||kind==0){
                o.unload(COL);var reopened=open(p,new ItemEntityAnvil(dir));reopened.tick(List.of(COL),3,2);reopened.flush(3,()->{});
                verify(reopened,disk,feet,fall,false,label+" physical reopen");
            }
        }finally{blocks.setBlock(8,y,8,0);blocks.setBlock(9,y,8,0);}
    }
    private static void supported(TicketedStockLevel level,LiveItemPhysics p,Path path,int species,int k,String control,List<String[]> fixture)throws Exception{
        String[] surface={"stone","bedrock","dirt","grass_block[snowy=false]"};
        String[] contact={"cobweb","sweet_berry_bush[age=0]","sweet_berry_bush[age=1]",
                "sweet_berry_bush[age=2]","sweet_berry_bush[age=3]","weeping_vines_plant"};
        boolean good=control.isEmpty();
        var feet=new Vec3(control.equals("ledge")?8.90:8.5,control.equals("floating")?64.125:64.0,8.5);
        var blocks=level.editable(COL).orElseThrow().world();String label=TYPES[species]+"/"+contact[k]+"/"+control;
        String below=switch(control){case "magma"->"magma_block";case "no floor"->"air";default->surface[(species+k)%surface.length];};
        String effect=switch(control){case "air"->"air";case "wet"->"water";case "powder"->"powder_snow";default->contact[k];};
        blocks.setBlock(8,63,8,state(below));blocks.setBlock(8,64,8,state(effect));
        try{
            var rows=new ArrayList<CompoundTag>();rows.add(row(species,feet,(k%2)==0,true));
            if(control.equals("opaque"))rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:oak_boat"),
                    "UUID",LiveItemEntities.uuidTag(new UUID(3242,2)),"Pos",vec(new Vec3(7.5,64,7.5)),"Motion",vec(ZERO))));
            var disk=new ItemEntityAnvil(path);disk.initializeIfAbsent(COL,rows,0,()->{});var o=open(p,disk);
            var r=p.stillDrySupportedReset(target(o).box(),feet,WIDTH[species],HEIGHT[species],7.5);
            if(good){
                eq(r!=null,true,label+" grounded contact");
                // Use the pinned native stationary whole-cell projection for
                // the same species, centered contact and state. At integer Y
                // the centered feet are still inside the selected target cell.
                int kind=k==5?5:10+k;var f=fixture.get((species*STATES.length+kind)*4);
                eq(Integer.parseInt(f[0]),species,label+" native species");eq(Integer.parseInt(f[1]),kind,label+" native state");
                raw(r.fall().pendingDistance(),bits(f[3]),label+" native contact before fallOn");
                eq(r.fall().landedDistance().isEmpty(),true,label+" no landing damage");
                var expected=new Vec3(bits(f[4]),bits(f[5]),bits(f[6]));
                if(expected.equals(ZERO))eq(r.stuck(),LiveItemEntities.ResidentStuck.NONE,label+" native no stick");
                else eq(r.stuck().scale(ONES),expected,label+" native sticky multiplier");
            }else if(!control.equals("opaque"))eq(r,null,label+" refused terrain receipt");
            long before=p.stillOwnerTerrainUses();
            o.tick(List.of(COL),1,2);o.flush(1,()->{});verify(o,disk,feet,good?0:7.5,true,label+" actual owner");
            eq(p.stillOwnerTerrainUses(),before+(good?1:0),label+" immutable cut admission");
            if(good){
                o.unload(COL);blocks.setBlock(8,64,8,0);
                var cold=open(p,new ItemEntityAnvil(path));cold.tick(List.of(COL),2,2);cold.flush(2,()->{});
                verify(cold,disk,feet,0,true,label+" reset survives restart without contact");
            }
        }finally{blocks.setBlock(8,63,8,0);blocks.setBlock(8,64,8,0);}
    }
    private static void refused(TicketedStockLevel level,LiveItemPhysics p,Path path,String kind)throws Exception{
        var feet=feet(0,0);var blocks=level.editable(COL).orElseThrow().world();
        blocks.setBlock(8,64,8,state(switch(kind){case "wet"->"ladder[facing=north,waterlogged=true]";case "powder"->"powder_snow";case "stone"->"stone";default->"sweet_berry_bush[age=3]";}));
        try{
            var rows=new ArrayList<CompoundTag>();rows.add(row(0,feet,true,kind.equals("ground")));
            if(kind.equals("opaque"))rows.add(new CompoundTag(Map.of("id",new StringTag("minecraft:oak_boat"),"UUID",LiveItemEntities.uuidTag(new UUID(3242,2)),"Pos",vec(new Vec3(6.5,64,6.5)),"Motion",vec(ZERO))));
            var disk=new ItemEntityAnvil(path);disk.initializeIfAbsent(COL,rows,0,()->{});var o=open(p,disk);
            if(Set.of("wet","powder","stone").contains(kind)){
                eq(p.stillDryResidentContact(target(o).box(),feet,WIDTH[0],HEIGHT[0],7.5),null,kind+" geometry refusal");
            }
            long before=p.stillOwnerTerrainUses();
            o.tick(List.of(COL),1,2);o.flush(1,()->{});
            verify(o,disk,feet,7.5,kind.equals("ground"),kind+" existing conservative owner");
            eq(p.stillOwnerTerrainUses(),before,kind+" no new cut");
        }finally{blocks.setBlock(8,64,8,0);}
    }
    private static void frozenTerrain(TicketedStockLevel level,LiveItemPhysics p,Path root)throws Exception{
        var feet=feet(0,0);var col=level.editable(COL).orElseThrow().world();
        var disk=new ItemEntityAnvil(root);disk.initializeIfAbsent(COL,List.of(row(0,feet,true,false)),0,()->{});
        var owner=open(p,disk);var body=target(owner).box();
        col.setBlock(8,64,8,state("cobweb"));
        try{
            var cut=p.prepareStillOwnerTerrain(body,feet,WIDTH[0],HEIGHT[0],7.5,false);
            eq(cut!=null,true,"real held endpoint snapshot");
            var contact=cut.contact();raw(contact.fall().pendingDistance(),0,"frozen contact");
            eq(contact.stuck(),LiveItemEntities.ResidentStuck.WEB,"frozen web");
            // No stale receipt is ever applied to the live body. A new
            // ordinary production turn obtains the new physical terrain.
            col.setBlock(8,64,8,0);
            eq(cut.contact(),contact,"old immutable endpoint");
            var fresh=p.prepareStillOwnerTerrain(body,feet,WIDTH[0],HEIGHT[0],7.5,false);
            raw(fresh.contact().fall().pendingDistance(),7.5,"new empty endpoint");
            long before=p.stillOwnerTerrainUses();
            owner.tick(List.of(COL),1,2);owner.flush(1,()->{});
            eq(p.stillOwnerTerrainUses(),before+1,"production used fresh read");
            verify(owner,disk,feet,7.5,false,"new physical terrain not old frozen web");
        }finally{col.setBlock(8,64,8,0);}
    }
    private static CompoundTag resident(Vec3 at,UUID id){
        var fields=new LinkedHashMap<>(row(0,at,true,false).children());
        fields.put("UUID",LiveItemEntities.uuidTag(id));return new CompoundTag(fields);
    }
    private static void observe(LiveItemEntities owner,Vec3 at){
        var zero=new Vec3(0,0,0);
        var body=new AuthoritativeMovement.Body(PlayerPose.STANDING,1,.6F,false,false,false,false,0,.08,true);
        var profile=new AuthoritativeMovement.Profile(AuthoritativeMovement.Mode.SURVIVAL,AuthoritativeMovement.Abilities.SURVIVAL,
                new AuthoritativeMovement.Posture(false,false,false,false,false),body);
        var motion=new AuthoritativeMovement.Snapshot(new AuthoritativeMovement.Physics(at,zero,true,false,false,false,null,false),
                new AuthoritativeMovement.Angles(0,0),profile,at,at,zero,0,0,0,false,0,true,false);
        owner.followSnowballs(new UUID(3242,99),999,motion,-1,-1,ResidentHostileSight.PLAIN,null,"still-test",true);
    }
    private static void regionalPeers(Path root)throws Exception{
        var left=new ChunkPos(-10,0);var right=new ChunkPos(10,0);
        var ids=List.of(new UUID(3242,100),new UUID(3242,101),new UUID(3242,102),new UUID(3242,103));
        var bodies=List.of(new Vec3(-151.5,64.2,8.5),new Vec3(-156.5,64.2,8.5),new Vec3(168.5,64.2,8.5),new Vec3(173.5,64.2,8.5));
        try(var level=ResidentWaterFallTest.level(0)){
            level.restoreTickets(List.of(new TicketSavedData.Restored(left,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31)),
                    new TicketSavedData.Restored(right,new ChunkTickets.Ticket(ChunkTickets.Type.FORCED,31))));
            for(var at:level.fullDemand())TicketedStockReadinessTest.install(level,at);
            level.promoteWaitingBodies();level.settleBetweenTicks();
            var placement=level.regionPlacement(0);var layout=new RegionLayout();layout.update(placement.players(),placement.tickets());
            var cut=layout.snapshot();eq(cut.regionsIn(0).size(),2,"two real ticket owners");
            var p=physics(level);var disk=new ItemEntityAnvil(root.resolve("entities"));
            var l=level.editable(left).orElseThrow().world();var r=level.editable(right).orElseThrow().world();
            for(int i=0;i<4;i++){
                var v=bodies.get(i);(i<2?l:r).setBlock(((int)Math.floor(v.x()))&15,64,8,state("cobweb"));
            }
            disk.initializeIfAbsent(left,List.of(resident(bodies.get(0),ids.get(0)),resident(bodies.get(1),ids.get(1))),0,()->{});
            disk.initializeIfAbsent(right,List.of(resident(bodies.get(2),ids.get(2)),resident(bodies.get(3),ids.get(3))),0,()->{});
            var owner=new LiveItemEntities(p,disk,new StockEntityIds(),UUID::randomUUID);
            owner.bindBodySeeds(new RegionCounters.Seeds(3242L,0),()->0L);
            owner.publishSpawnRegionCut(cut,0);
            for(var at:List.of(left,right))owner.activate(at);
            var holders=owner.loadedColumns();var demand=Set.copyOf(level.fullDemand());
            // The other cow is present in each actual packed section,
            // outside the captured body's isolation shell. The first
            // follower intersects one current body and must fence it.
            observe(owner,bodies.getFirst());
            long before=p.stillOwnerTerrainUses();owner.tick(List.of(left,right),1,2);owner.flush(1,()->{});
            eq(p.stillOwnerTerrainUses(),before+3,"three positive owner cuts, one follower refusal");
            // That refused read-cut candidate may still use its pre-existing
            // isolated vertical/contact fallback; it must not count as a
            // captured owner turn nor lose the existing physical reset.
            var stored=new HashMap<UUID,CompoundTag>();
            for(var at:List.of(left,right))for(var row:disk.read(at).entities())stored.put(LiveItemEntities.uuid(row.children().get("UUID")),row);
            for(int i=0;i<4;i++)raw(((DoubleTag)stored.get(ids.get(i)).children().get("fall_distance")).value(),0,"existing coordinator fallback or owner cut "+i);
            observe(owner,new Vec3(0,64.2,8.5));owner.tick(List.of(left,right),2,2);owner.flush(2,()->{});
            eq(p.stillOwnerTerrainUses(),before+7,"all four new owner cuts after follower withdrawal");
            for(var at:List.of(left,right))for(var row:disk.read(at).entities())raw(((DoubleTag)row.children().get("fall_distance")).value(),0,"fresh physical zero");
            eq(owner.loadedColumns(),holders,"no new holder");eq(Set.copyOf(level.fullDemand()),demand,"no new FULL demand");
            for(var at:holders)owner.unload(at);
            var coldDisk=new ItemEntityAnvil(root.resolve("entities"));
            var cold=new LiveItemEntities(p,coldDisk,new StockEntityIds(),UUID::randomUUID);
            cold.bindBodySeeds(new RegionCounters.Seeds(3242L,0),()->0L);
            cold.publishSpawnRegionCut(cut,0);for(var at:List.of(left,right))cold.activate(at);
            eq(cold.mobViews().size(),4,"four physical cold residents");
            cold.tick(List.of(left,right),3,2);cold.flush(3,()->{});
            eq(p.stillOwnerTerrainUses(),before+11,"four current cold owner cuts");
            for(var at:List.of(left,right))for(var row:coldDisk.read(at).entities())raw(((DoubleTag)row.children().get("fall_distance")).value(),0,"cold physical zero");
            eq(cold.loadedColumns(),holders,"same owner columns after cold");eq(Set.copyOf(level.fullDemand()),demand,"cold unchanged FULL demand");
        }
    }
    public static void main(String[] args)throws Exception{
        List<String[]> rows;
        try(var in=Objects.requireNonNull(ResidentNoAiStillContactTest.class.getResourceAsStream("resident-noai-still-contact-0a957126.tsv"));var r=new BufferedReader(new InputStreamReader(in,StandardCharsets.US_ASCII))){
            rows=r.lines().map(s->s.split("\\|")).toList();
        }
        eq(rows.size(),420,"native rows");var root=Files.createTempDirectory("resident-noai-still-contact");boolean old=args.length>0;
        try(var level=ResidentWaterFallTest.level(0);var hold=level.holdSpawn(COL)){
            level.settleBetweenTicks();level.startWork(COL,true);level.startWork(COL,false);
            var p=physics(level);
            if(args.length>0&&args[0].equals("ground-probe")){
                // Runs against the baseline classes too; no new diagnostic API.
                var pos=new Vec3(8.5,64,8.5);var blocks=level.editable(COL).orElseThrow().world();
                blocks.setBlock(8,63,8,state("stone"));blocks.setBlock(8,64,8,state("cobweb"));
                var disk=new ItemEntityAnvil(root.resolve("ground-probe"));disk.initializeIfAbsent(COL,List.of(row(0,pos,true,true)),0,()->{});
                var o=open(p,disk);o.tick(List.of(COL),1,2);o.flush(1,()->{});
                verify(o,disk,pos,0,true,"grounded stock web reset");return;
            }
            if(args.length>0){
                // Baseline physical probe uses existing owner, not a new diagnostic method.
                var pos=feet(0,0);level.editable(COL).orElseThrow().world().setBlock(8,64,8,state("ladder"));
                var disk=new ItemEntityAnvil(root.resolve("old"));disk.initializeIfAbsent(COL,List.of(row(0,pos,true,false)),0,()->{});
                var o=open(p,disk);o.tick(List.of(COL),1,2);o.flush(1,()->{});verify(o,disk,pos,0,false,"old still ladder native reset");return;
            }
            int i=0;
            for(int s=0;s<TYPES.length;s++)for(int k=0;k<STATES.length;k++)for(int g=0;g<4;g++){
                var f=rows.get(i);eq(Integer.parseInt(f[0]),s,"species");eq(Integer.parseInt(f[1]),k,"state");eq(Integer.parseInt(f[2]),g,"geometry");
                scene(level,p,root.resolve("scene-"+(i++)),s,k,g,f);
            }
            frozenTerrain(level,p,root.resolve("frozen"));
            regionalPeers(root.resolve("regional"));
            for(var kind:List.of("wet","powder","stone","opaque","ground"))refused(level,p,root.resolve(kind),kind);
            for(int sp=0;sp<7;sp++)for(int k=0;k<6;k++)supported(level,p,root.resolve("ground-"+sp+"-"+k),sp,k,"",rows);
            for(String control:List.of("no floor","floating","ledge","magma","air","wet","powder","opaque"))
                supported(level,p,root.resolve("ground-"+control),0,0,control,rows);
            System.out.println("immutable owner cut: frozen web/new air, four real residents in two forced regions, actual follower refusal then fresh cuts and cold re-admission");
            System.out.println("grounded: 42 real reset-before-fallOn scenes, 42 Anvil restarts, 8 refusal controls");
            System.out.println("ResidentNoAiStillContactTest: 420 native held stationary contact projections, 840 actual body turns, 56 physical Anvil restarts, seven stock species, nine climbables/web/four berry ages, 5 conservative controls");
        }finally{try(var p=Files.walk(root)){for(var f:p.sorted(Comparator.reverseOrder()).toList())Files.delete(f);}}
    }
}
