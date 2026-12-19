package calcite.world;

import calcite.world.FeatureRegion.Pos;
import calcite.world.StockStructureProcessors.Block;
import calcite.world.StockStructureTemplates.Template;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** Template and fossil features, including their processors and saved entities. */
final class TemplateDecoration {
    private record Entry(Block block,int templateY) {}
    private static final String[] ROTATIONS={"none","clockwise_90","180","counterclockwise_90"};
    private static final int[] WEST_X={-1,0,1,0},WEST_Z={0,-1,0,1};
    private static final int[] NORTH_X={0,1,0,-1},NORTH_Z={-1,0,1,0};
    private final StockStructureTemplates templates;
    private final FeatureFacts facts;

    TemplateDecoration(StockStructureTemplates templates,FeatureFacts facts) {
        this.templates=templates; this.facts=facts;
    }

    private StockStructureTemplates assets() {
        if(templates==null)throw new IllegalStateException("template features require stock template assets");
        return templates;
    }
    private static int rotation(String name) {
        for(int i=0;i<ROTATIONS.length;i++)if(ROTATIONS[i].equals(name))return i;
        throw new IllegalArgumentException("unknown template rotation "+name);
    }
    private List<Map<?,?>> processors(Object raw) {
        if(raw==null)return List.of();
        if(raw instanceof String id) {
            if(id.equals("minecraft:empty"))return List.of();
            raw=assets().processors(ClimateRouter.qualified(id));
        }
        if(raw instanceof Map<?,?> m)raw=m.get("processors");
        var result=new ArrayList<Map<?,?>>();
        for(var p:ClimateRouter.list(raw))result.add(SurfaceAssets.map(p));
        return result;
    }
    boolean template(Map<?,?> config,FeatureRegion w,WorldgenRandom random,Pos p) {
        var entries=ClimateRouter.list(config.get("templates"));
        long sum=0;
        for(var item:entries) {
            int weight=SurfaceAssets.i(SurfaceAssets.map(item).get("weight"));
            if(weight<0)throw new IllegalArgumentException("negative template weight");
            sum+=weight;
        }
        if(sum<=0||sum>Integer.MAX_VALUE)throw new IllegalStateException("invalid template weights");
        int pick=random.nextInt((int)sum);
        Map<?,?> selected=null;
        for(var item:entries) {
            var row=SurfaceAssets.map(item);
            if((pick-=SurfaceAssets.i(row.get("weight")))<0) { selected=SurfaceAssets.map(row.get("data"));break; }
        }
        if(selected==null)throw new IllegalStateException("missing template selection");
        int turn;
        if(selected.containsKey("rotations")) {
            var choices=ClimateRouter.list(selected.get("rotations"));
            turn=rotation(SurfaceAssets.text(choices.get(random.nextInt(choices.size()))));
        } else turn=random.nextInt(4);
        var t=assets().template(ClimateRouter.qualified(SurfaceAssets.text(selected.get("id"))));
        int hx=t.sizeX()/2,hz=t.sizeZ()/2;
        int x=p.x()+WEST_X[turn]*hx+NORTH_X[turn]*hz;
        int z=p.z()+WEST_Z[turn]*hx+NORTH_Z[turn]*hz;
        return place(t,w,random,x,p.y(),z,turn,processors(config.get("processors")),3,null);
    }
    boolean fossil(Map<?,?> config,FeatureRegion w,WorldgenRandom random,Pos p) {
        int turn=random.nextInt(4);
        var bases=ClimateRouter.list(config.get("fossil_structures"));
        var overlays=ClimateRouter.list(config.get("overlay_structures"));
        if(bases.isEmpty()||bases.size()!=overlays.size())throw new IllegalArgumentException("invalid fossil templates");
        int index=random.nextInt(bases.size());
        var base=assets().template(ClimateRouter.qualified(SurfaceAssets.text(bases.get(index))));
        var overlay=assets().template(ClimateRouter.qualified(SurfaceAssets.text(overlays.get(index))));
        int sx=(turn&1)==0?base.sizeX():base.sizeZ(),sz=(turn&1)==0?base.sizeZ():base.sizeX();
        int lx=p.x()-sx/2,lz=p.z()-sz/2,lowest=p.y();
        for(int x=0;x<sx;x++)for(int z=0;z<sz;z++)
            lowest=Math.min(lowest,w.height(WorldChunk.Heightmap.OCEAN_FLOOR_WG,lx+x,lz+z));
        int y=Math.max(w.level().minY()+10,lowest-15-random.nextInt(10));
        int x=lx,z=lz;
        switch(turn) {
            case 1 -> x+=base.sizeZ()-1;
            case 2 -> { x+=base.sizeX()-1;z+=base.sizeZ()-1; }
            case 3 -> z+=base.sizeX()-1;
        }
        int[] a=StructureStarts.transform(0,0,turn,0,0);
        int[] b=StructureStarts.transform(base.sizeX()-1,base.sizeZ()-1,turn,0,0);
        int minX=x+Math.min(a[0],b[0]),maxX=x+Math.max(a[0],b[0]);
        int minZ=z+Math.min(a[1],b[1]),maxZ=z+Math.max(a[1],b[1]);
        int empty=0;
        for(int py:new int[]{y+base.sizeY()-1,y})for(int px:new int[]{maxX,minX})for(int pz:new int[]{maxZ,minZ}) {
            int state=w.state(new Pos(px,py,pz));
            String block=FeatureFacts.block(state);
            if(ChunkProperties.vanilla26_4_1().air(state)||block.equals("minecraft:lava")||block.equals("minecraft:water"))empty++;
        }
        if(empty>SurfaceAssets.i(config.get("max_empty_corners_allowed")))return false;
        int cx=(p.x()>>4)<<4,cz=(p.z()>>4)<<4;
        int[] bounds={cx-16,cz-16,cx+31,cz+31};
        place(base,w,random,x,y,z,turn,processors(config.get("fossil_processors")),260,bounds);
        place(overlay,w,random,x,y,z,turn,processors(config.get("overlay_processors")),260,bounds);
        return true;
    }
    private static boolean inside(Pos p,int[] bounds) {
        return bounds==null||p.x()>=bounds[0]&&p.z()>=bounds[1]&&p.x()<=bounds[2]&&p.z()<=bounds[3];
    }
    private boolean place(Template t,FeatureRegion w,WorldgenRandom random,int x,int y,int z,int turn,
                          List<Map<?,?>> processors,int flags,int[] bounds) {
        if(t.palettes().isEmpty()||t.sizeX()<1||t.sizeY()<1||t.sizeZ()<1)return false;
        var palette=t.palettes().get(random.nextInt(t.palettes().size()));
        if(palette.isEmpty()&&!t.entities())return false;
        var processing=new StockStructureProcessors(facts,w);
        var result=new ArrayList<Entry>();
        boolean capped=processors.stream().anyMatch(p->"minecraft:capped".equals(p.get("processor_type")));
        for(var b:palette) {
            int[] at=StructureStarts.transform(b.x(),b.z(),turn,0,0);
            var pos=new Pos(x+at[0],y+b.y(),z+at[1]);
            if(!capped&&!inside(pos,bounds))continue;
            Block current=new Block(pos.x(),pos.y(),pos.z(),b.state(),b.data());
            for(var processor:processors) {
                if("minecraft:capped".equals(processor.get("processor_type")))continue;
                current=processing.apply(processor,current,b.y(),x,y,z,random);
                if(current==null)break;
            }
            if(current!=null)result.add(new Entry(current,b.y()));
        }
        for(var processor:processors) {
            if(!"minecraft:capped".equals(processor.get("processor_type")))continue;
            var selection=new WorldgenRandom.Legacy(w.seed()).forkPositional().at(x,y,z);
            var limit=CarverProviders.integer(processor.get("limit"),0,Integer.MAX_VALUE);
            int most=Math.min(limit.sample().draw(selection),result.size());
            if(most<1)continue;
            var order=new ArrayList<Integer>();
            for(int i=0;i<result.size();i++)order.add(i);
            for(int i=order.size();i>1;i--)Collections.swap(order,i-1,selection.nextInt(i));
            var delegate=SurfaceAssets.map(processor.get("delegate"));
            int replaced=0;
            for(int index:order) {
                if(replaced>=most)break;
                var entry=result.get(index);
                var after=processing.apply(delegate,entry.block(),entry.templateY(),x,y,z,random);
                if(after!=null&&!after.equals(entry.block())) {
                    result.set(index,new Entry(after,entry.templateY()));
                    replaced++;
                }
            }
        }
        for(var entry:result) {
            var b=entry.block();var pos=new Pos(b.x(),b.y(),b.z());
            if(!inside(pos,bounds)||!w.canWrite(pos))continue;
            int state=StockBlockTransforms.rotate(b.state(),turn);
            if(facts.blockEntity(state))StockTemplateBlockEntities.kind(state,b.data());
            if(!w.set(pos,state,flags))continue;
            if(facts.blockEntity(state)) {
                long loot=b.data()!=null&&b.data().children().containsKey("LootTable")?random.nextLong():0;
                w.templateEntity(pos,state,b.data(),loot);
            }
        }
        for(var entity:t.entityAnchors()) {
            int[] at=StructureStarts.transform(entity.x(),entity.z(),turn,0,0);
            var pos=new Pos(x+at[0],y+entity.y(),z+at[1]);
            if(inside(pos,bounds)&&w.canWrite(pos))StockTemplateEntities.place(entity,w,x,y,z,turn);
        }
        return true;
    }
}
