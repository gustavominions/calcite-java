package calcite.runtime;

import calcite.game.Aabb;
import calcite.game.BlockPos;
import calcite.game.MovementShapeCatalog;
import calcite.game.ShapeCollision;
import calcite.game.SheepGrazing;
import calcite.game.Vec3;
import calcite.wire.NbtCodec.StringTag;
import calcite.world.ChunkPos;
import calcite.world.VanillaWorldRegistries;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Objects;

/** Loose-item collision and fluid observations from the ticketed dimension. */
public final class LiveItemPhysics implements LiveItemEntities.World, calcite.game.ExperienceOrb.World {
    private final TicketedStockLevel level;
    private final MovementShapeCatalog shapes;
    private final int minY,maxY;
    private calcite.game.FluidCurrents.Blocks residentFluids;
    private final LivePlayWorld grazingEdits;
    private final java.util.function.BooleanSupplier mobGriefing,mobDrops;
    private final VanillaWorldRegistries registry=VanillaWorldRegistries.v26_4_1();
    public LiveItemPhysics(TicketedStockLevel level,MovementShapeCatalog shapes,int minY,int maxY){
        this(level,shapes,minY,maxY,null,false,true);
    }
    LiveItemPhysics(TicketedStockLevel level,MovementShapeCatalog shapes,int minY,int maxY,
                    LivePlayWorld grazingEdits,boolean mobGriefing,boolean mobDrops){
        this(level,shapes,minY,maxY,grazingEdits,()->mobGriefing,()->mobDrops);
    }
    LiveItemPhysics(TicketedStockLevel level,MovementShapeCatalog shapes,int minY,int maxY,
                    LivePlayWorld grazingEdits,java.util.function.BooleanSupplier mobGriefing,
                    java.util.function.BooleanSupplier mobDrops){
        this.level=Objects.requireNonNull(level);this.shapes=Objects.requireNonNull(shapes);
        if(minY>=maxY)throw new IllegalArgumentException("invalid dimension bounds");
        this.minY=minY;this.maxY=maxY;
        if(grazingEdits!=null)grazingEdits.lids.clearance(this::clearSpawnBox);
        this.grazingEdits=grazingEdits;this.mobGriefing=Objects.requireNonNull(mobGriefing);
        this.mobDrops=Objects.requireNonNull(mobDrops);
    }
    @Override public int landingDamage(Aabb body,Vec3 feet,Vec3 moved,double distance,double safe,double multiplier){
        return landingDamage(body,feet,moved,distance,safe,multiplier,java.util.function.DoubleUnaryOperator.identity());
    }
    @Override public int landingDamage(Aabb body,Vec3 feet,Vec3 moved,double distance,double safe,double multiplier,
                                       java.util.function.DoubleUnaryOperator effective){
        var support=calcite.game.BodyKinematics.support(this::blocks,body,feet,moved.x(),moved.z(),false).orElse(null);
        var on=StockLanding.onBlock(level,feet,support);
        return StockLanding.damage(level.block(on).orElse(0),shapes,distance,safe,multiplier,effective);
    }
    private static final int HONEY=VanillaWorldRegistries.v26_4_1().blockStates().decode(new StringTag("minecraft:honey_block"));
    private java.util.function.Consumer<Vec3> honeySound=at->{};
    void honeySound(java.util.function.Consumer<Vec3> sink){honeySound=Objects.requireNonNull(sink);}
    @Override public boolean itemLanded(Vec3 feet,Vec3 moved,boolean silent){
        var support=calcite.game.BodyKinematics.support(this::blocks,box(feet),feet,moved.x(),moved.z(),false).orElse(null);
        var on=StockLanding.onBlock(level,feet,support);
        if(level.block(on).orElse(0)!=HONEY)return false;
        if(!silent)honeySound.accept(feet);
        return true;
    }
    @Override public boolean available(ChunkPos column){return level.full(column).isPresent();}
    @Override public int minY(){return minY;}
    @Override public boolean residentInLava(calcite.game.Aabb body){
        return residentFluids!=null&&calcite.game.FluidCurrents.at(residentFluids,body,true,null).lavaDepth()>0;
    }
    void residentFluids(calcite.game.FluidCurrents.Blocks cells){residentFluids=Objects.requireNonNull(cells);}
    @Override public calcite.game.BodyKinematics.Fall residentFall(Aabb box,Vec3 ask,Vec3 moved,double prior,boolean land){
        return residentFluids==null?LiveItemEntities.World.super.residentFall(box,ask,moved,prior,land)
                :ResidentFallContact.after(residentFluids,box,ask,moved,prior,land);
    }
    @Override public int minimumY(){return minY;}
    @Override public java.util.List<calcite.game.BodyKinematics.Contact> blocks(Aabb area){
        var out=new ArrayList<calcite.game.BodyKinematics.Contact>();
        for(int y=floor(area.minY())-1;y<=floor(area.maxY());y++)for(int z=floor(area.minZ());z<=floor(area.maxZ());z++)
            for(int x=floor(area.minX());x<=floor(area.maxX());x++){
                if(y<minY||y>=maxY)continue;
                var pos=new BlockPos(x,y,z);var state=level.block(pos);
                var shape=state.isPresent()?shapes.byState(state.getAsInt()).move(x,y,z):
                        ShapeCollision.Shape.of(new Aabb(x,y,z,x+1,y+1,z+1));
                if(ShapeCollision.meetsBlock(shape,pos,area))
                    out.add(new calcite.game.BodyKinematics.Contact(pos,shape));
            }
        return java.util.List.copyOf(out);
    }
    @Override public boolean underwaterEyes(calcite.game.ExperienceOrb orb){
        var p=orb.position();return fluid(new Vec3(p.x(),p.y()+calcite.game.ExperienceOrb.EYES-.125,p.z()))==LiveItemEntities.Fluid.WATER;
    }
    @Override public boolean inLavaBlock(calcite.game.ExperienceOrb orb){return fluid(orb.position())==LiveItemEntities.Fluid.LAVA;}
    @Override public float supportFriction(calcite.game.ExperienceOrb orb,BlockPos support){return (float)groundFriction(orb.position());}
    private static Aabb box(Vec3 p){return new Aabb(p.x()-.125,p.y(),p.z()-.125,p.x()+.125,p.y()+.25,p.z()+.125);}
    private static int floor(double n){return (int)Math.floor(n);}
    @Override public LiveItemEntities.Move move(Vec3 position,Vec3 velocity){
        return moveBody(position,velocity,.25,.25);
    }
    @Override public LiveItemEntities.Move moveBody(Vec3 position,Vec3 velocity,double width,double height){
        var body=new Aabb(position.x()-width/2,position.y(),position.z()-width/2,
                position.x()+width/2,position.y()+height,position.z()+width/2);
        var area=body.sweep(velocity.x(),velocity.y(),velocity.z());
        var search=area.inflate(1,1,1);
        var shapesHere=new ArrayList<ShapeCollision.Shape>();
        for(int y=floor(search.minY());y<=floor(search.maxY());y++)for(int z=floor(search.minZ());z<=floor(search.maxZ());z++)
            for(int x=floor(search.minX());x<=floor(search.maxX());x++){
                if(y<minY||y>=maxY)continue;
                var at=new BlockPos(x,y,z);
                var state=level.block(at);
                var shape=state.isPresent()?shapes.byState(state.getAsInt()).move(x,y,z):
                        ShapeCollision.Shape.of(new Aabb(x,y,z,x+1,y+1,z+1));
                if(ShapeCollision.meetsBlock(shape,at,area))shapesHere.add(shape);
            }
        Vec3 moved=ShapeCollision.clip(shapesHere,body,velocity);
        boolean vertical=velocity.y()!=moved.y(), ground=velocity.y()<0&&vertical;
        double vx=Math.abs(moved.x()-velocity.x())>=1.0e-5F?0:velocity.x();
        double vy=ground?velocity.y():vertical?0:velocity.y();
        double vz=Math.abs(moved.z()-velocity.z())>=1.0e-5F?0:velocity.z();
        double resolved=moved.x()*moved.x()+moved.y()*moved.y()+moved.z()*moved.z();
        double requested=velocity.x()*velocity.x()+velocity.y()*velocity.y()+velocity.z()*velocity.z();
        boolean update=resolved>1.0e-7||requested-resolved<1.0e-7;
        var next=update?new Vec3(position.x()+moved.x(),position.y()+moved.y(),position.z()+moved.z()):position;
        return new LiveItemEntities.Move(next,new Vec3(vx,vy,vz),ground);
    }
    @Override public calcite.game.BlockRaycast.Hit traceProjectile(Vec3 from,Vec3 to){
        return calcite.game.BlockRaycast.trace(new calcite.game.BlockRaycast.Shapes(){
            public java.util.List<Aabb> boxes(BlockPos pos,calcite.game.BlockRaycast.ShapeKind kind){
                var state=level.block(pos);
                return state.isPresent()?shapes.byState(state.getAsInt()).boxes():java.util.List.of(new Aabb(0,0,0,1,1,1));
            }
        },from,to,calcite.game.BlockRaycast.ShapeKind.COLLIDER,calcite.game.BlockRaycast.FluidMode.NONE);
    }
    @Override public boolean spawnPosition(String type,BlockPos at){
        // Read a single resident column. An unheld column or unclassified appended state cannot spawn.
        try{
            var column=level.editable(new ChunkPos(at.x()>>4,at.z()>>4));
            if(column.isEmpty())return false;
            var blocks=column.orElseThrow().world();int x=at.x()&15,y=at.y(),z=at.z()&15;
            if(y<=blocks.minY()||y>=blocks.maxYExclusive()-1)return false;
            int floor=blocks.block(x,y-1,z);
            Boolean floorLid=grazingEdits!=null&&ResidentSpawnPosition.lidded(floor)?grazingEdits.lids.active(at.offset(0,-1,0)):null;
            return ResidentSpawnPosition.allows(type,floor,spawnEmptyState(at,blocks.block(x,y,z)),
                    spawnEmptyState(at.offset(0,1,0),blocks.block(x,y+1,z)),floorLid);
        }catch(IOException invalid){throw new IllegalStateException("could not read resident spawn column",invalid);}
    }
    private ResidentPistonShape piston(BlockPos at){
        return grazingEdits==null?null:grazingEdits.blockEntity(at).map(ResidentPistonShape::read).orElse(null);
    }
    private int spawnEmptyState(BlockPos at,int state){
        if(grazingEdits!=null&&ResidentSpawnPosition.lidded(state))
            return grazingEdits.lids.progress(at)>0?0:state;
        if(!ResidentPistonShape.moving(state))return state;
        var motion=piston(at);
        // Only the moving shape's full-cube test can block these types at their feet/head.
        return motion!=null&&!motion.whole()?0:state;
    }
    @Override public boolean drySpawnCell(int x,int y,int z){
        if(y<minY||y>=maxY)return true;
        var state=level.block(new BlockPos(x,y,z));if(state.isEmpty())return false;
        var props=calcite.world.ChunkProperties.vanilla26_4_1();int id=state.getAsInt();
        return id>=0&&id<props.stateCount()&&!props.fluid(id);
    }
    @Override public boolean canSpawnBody(BlockPos at,double width,double height){
        double r=width/2;
        var body=new Aabb(at.x()+.5-r,at.y(),at.z()+.5-r,at.x()+.5+r,at.y()+height,at.z()+.5+r);
        return clearSpawnBox(body);
    }
    private boolean clearSpawnBox(Aabb body){
        // The floor predicate has already checked support. Check the body plus the native
        // one-cell collision shell, since a piston's pieces can cross its cell boundary.
        int lx=floor(body.minX()-1e-7)-1,hx=floor(body.maxX()+1e-7)+1,
                lz=floor(body.minZ()-1e-7)-1,hz=floor(body.maxZ()+1e-7)+1;
        int ly=floor(body.minY()-1e-7)-1,hy=floor(body.maxY()+1e-7)+1;
        for(int z=lz;z<=hz;z++)for(int y=ly;y<=hy;y++)for(int x=lx;x<=hx;x++){
            int edges=(x==lx||x==hx?1:0)+(y==ly||y==hy?1:0)+(z==lz||z==hz?1:0);
            if(edges==3||y<minY||y>=maxY)continue;
            var p=new BlockPos(x,y,z);var state=level.block(p);
            if(state.isEmpty()){if(edges==0)return false;continue;}
            int id=state.getAsInt();
            if(id<0||id>=shapes.stateCount())return false;
            java.util.List<Aabb> boxes;
            if(ResidentPistonShape.moving(id)){
                var motion=piston(p);
                if(motion==null)return false;
                boxes=motion.boxes(shapes);
            }else{
                if(edges==2)continue;
                float progress=grazingEdits!=null&&ResidentSpawnPosition.lidded(id)?grazingEdits.lids.progress(p):0;
                boxes=progress>0?java.util.List.of(LiveShulkerLids.box(id,progress)):shapes.byState(id).boxes();
            }
            for(var box:boxes)if(ShapeCollision.meets(body,box.move(x,y,z)))return false;
        }
        return true;
    }
    @Override public boolean canStand(BlockPos at,double width,double height){
        double r=width/2;
        var body=new Aabb(at.x()+.5-r,at.y()+1e-5,at.z()+.5-r,at.x()+.5+r,at.y()+height,at.z()+.5+r);
        var foot=new Aabb(body.minX(),at.y()-.08,body.minZ(),body.maxX(),at.y(),body.maxZ());
        boolean support=false;
        for(int y=at.y()-1;y<=Math.floor(body.maxY());y++)
            for(int z=(int)Math.floor(body.minZ());z<=(int)Math.floor(body.maxZ());z++)
                for(int x=(int)Math.floor(body.minX());x<=(int)Math.floor(body.maxX());x++){
                    var state=level.block(new BlockPos(x,y,z));if(state.isEmpty())return false;
                    var shape=shapes.byState(state.getAsInt()).move(x,y,z);
                    for(var box:shape.boxes()){
                        if(ShapeCollision.meets(box,body))return false;
                        if(box.intersects(foot))support=true;
                    }
                }
        return support;
    }
    @Override public java.util.Optional<java.util.List<String>> structureReferences(BlockPos at){
        return java.util.Optional.of(level.structureReferences(at));
    }
    @Override public boolean netherBricksBelow(BlockPos at){
        var state=level.block(at.offset(0,-1,0));
        return state.isPresent()&&registry.commandText(state.getAsInt()).equals("minecraft:nether_bricks");
    }
    @Override public boolean structureContains(BlockPos at,String structure,boolean piece){return structureContains(at,structure,piece,0);}
    @Override public boolean structureContains(BlockPos at,String structure,boolean piece,int padding){return level.structureContains(at,structure,piece,padding);}
    @Override public java.util.Optional<String> biome(BlockPos at){return level.biome(at);}
    @Override public boolean spawnOriginOpen(BlockPos p){
        return level.spawnOriginOpen(p,state->{
            float progress=grazingEdits!=null&&ResidentSpawnPosition.lidded(state)?grazingEdits.lids.progress(p):0;
            return ResidentSpawnPosition.conductor(state,progress);
        });
    }
    @Override public java.util.OptionalInt surface(int x,int z){return level.surface(x,z);}
    @Override public int light(BlockPos at,boolean sky){return level.light(at,sky);}
    @Override public boolean grassBelow(BlockPos at){
        return grassBlock(at.offset(0,-1,0));
    }
    @Override public boolean myceliumBelow(BlockPos at){
        var state=level.block(at.offset(0,-1,0));if(state.isEmpty())return false;
        String text=registry.commandText(state.getAsInt());
        return text.equals("minecraft:mycelium")||text.startsWith("minecraft:mycelium[");
    }
    @Override public boolean grassBlock(BlockPos at){
        var s=level.block(at);
        return s.isPresent()&&registry.commandText(s.getAsInt()).startsWith("minecraft:grass_block");
    }
    @Override public boolean edible(BlockPos at){
        var state=level.block(at);if(state.isEmpty())return false;
        String text=registry.commandText(state.getAsInt());int bracket=text.indexOf('[');
        return switch(bracket<0?text:text.substring(0,bracket)){
            case "minecraft:short_grass","minecraft:short_dry_grass","minecraft:tall_dry_grass","minecraft:fern" -> true;
            default -> false;
        };
    }
    @Override public boolean mobGriefing(){return mobGriefing.getAsBoolean();}
    @Override public boolean mobDrops(){return mobDrops.getAsBoolean();}
    @Override public void ignite(BlockPos hit,calcite.game.FlowingFluid.Direction face)throws IOException{
        if(!mobGriefing()||grazingEdits==null||face==null)return;
        var at=face.move(hit);
        var state=LiveFirePlacement.state(at,level::block,shapes);
        if(state.isPresent())grazingEdits.replace(at,state.getAsInt());
    }
    @Override public void graze(SheepGrazing.Change change,BlockPos at)throws IOException{
        if(!mobGriefing()||grazingEdits==null)return;
        switch(change){
            case NONE -> {}
            case BREAK_WITHOUT_DROPS -> {
                if(edible(at))grazingEdits.replace(at,registry.blockStates().decode(new StringTag("minecraft:air")));
            }
            case GRASS_TO_DIRT -> {
                if(grassBlock(at))grazingEdits.replace(at,registry.blockStates().decode(new StringTag("minecraft:dirt")),2);
            }
        }
    }
    @Override public LiveItemEntities.Fluid fluid(Vec3 position){
        var state=level.block(new BlockPos(floor(position.x()),floor(position.y()+.125),floor(position.z())));
        if(state.isEmpty())return LiveItemEntities.Fluid.NONE;
        String text=registry.commandText(state.getAsInt());
        if(text.equals("minecraft:lava")||text.startsWith("minecraft:lava["))return LiveItemEntities.Fluid.LAVA;
        if(text.equals("minecraft:water")||text.startsWith("minecraft:water[")||text.contains("waterlogged=true")
                ||text.startsWith("minecraft:bubble_column"))return LiveItemEntities.Fluid.WATER;
        return LiveItemEntities.Fluid.NONE;
    }
    @Override public double groundFriction(Vec3 position){
        var state=level.block(new BlockPos(floor(position.x()),floor(position.y()-.01),floor(position.z())));
        if(state.isEmpty())return .6;
        String text=registry.commandText(state.getAsInt());
        if(text.startsWith("minecraft:blue_ice"))return .989;
        if(text.startsWith("minecraft:ice")||text.startsWith("minecraft:packed_ice")||text.startsWith("minecraft:frosted_ice"))return .98;
        if(text.startsWith("minecraft:slime_block"))return .8;
        return .6;
    }
}
