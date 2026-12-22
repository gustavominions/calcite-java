package calcite.world;

import java.util.Map;

/** Detached density transforms without a world blender or structure context. */
final class DensityExtended {
    private DensityExtended() {}

    static DirectDensitySlice.Root warp(DirectDensitySlice.Root value, DirectDensitySlice.Root dx,
                                        DirectDensitySlice.Root dy, DirectDensitySlice.Root dz, Float cx, Float cy, Float cz) {
        boolean flat = (value.axes() & 2) == 0;
        int axes = value.axes() | dx.axes() | dy.axes() | dz.axes();
        boolean constant=cx!=null && cy!=null && cz!=null;
        var src=value.sampler();
        return new DirectDensitySlice.Root(axes, value.range(), new DirectDensitySlice.Sampler() {
            private TerrainNoise.Volume output;
            private int[] xs,ys,zs;
            private boolean filled;

            @Override public float sample(int x,int y,int z) {
                int a=constant?(int)(float)cx:(int)dx.sampler().sample(x,y,z);
                int b=constant?(int)(float)cy:flat?0:(int)dy.sampler().sample(x,y,z);
                int c=constant?(int)(float)cz:(int)dz.sampler().sample(x,y,z);
                return src.sample(x+a,flat&&!constant?0:y+b,z+c);
            }

            @Override public void beginVolume(TerrainNoise.Volume v) {
                output=v;
                filled=false;
                if(constant) {
                    src.beginVolume(new TerrainNoise.Volume(v.width(),v.height(),v.depth(),v.x()+(int)(float)cx,
                            v.y()+(int)(float)cy,v.z()+(int)(float)cz,v.stepX(),v.stepY(),v.stepZ()));
                    filled=true;
                    return;
                }
                int n=v.size();
                xs=new int[n];ys=new int[n];zs=new int[n];
                dx.sampler().beginVolume(v);
                for(int z=0;z<v.depth();z++) for(int x=0;x<v.width();x++) for(int y=0;y<v.height();y++) {
                    int i=(z*v.width()+x)*v.height()+y;
                    int bx=v.x()+x*v.stepX(), by=v.y()+y*v.stepY(), bz=v.z()+z*v.stepZ();
                    xs[i]=bx+(int)dx.sampler().inVolume(bx,by,bz);
                }
                if(!flat) dy.sampler().beginVolume(v);
                for(int z=0;z<v.depth();z++) for(int x=0;x<v.width();x++) for(int y=0;y<v.height();y++) {
                    int i=(z*v.width()+x)*v.height()+y;
                    int bx=v.x()+x*v.stepX(), by=v.y()+y*v.stepY(), bz=v.z()+z*v.stepZ();
                    ys[i]=flat?0:by+(int)dy.sampler().inVolume(bx,by,bz);
                }
                dz.sampler().beginVolume(v);
                int minX=Integer.MAX_VALUE,minY=Integer.MAX_VALUE,minZ=Integer.MAX_VALUE;
                int maxX=Integer.MIN_VALUE,maxY=Integer.MIN_VALUE,maxZ=Integer.MIN_VALUE;
                for(int z=0;z<v.depth();z++) for(int x=0;x<v.width();x++) for(int y=0;y<v.height();y++) {
                    int i=(z*v.width()+x)*v.height()+y;
                    int bx=v.x()+x*v.stepX(), by=v.y()+y*v.stepY(), bz=v.z()+z*v.stepZ();
                    zs[i]=bz+(int)dz.sampler().inVolume(bx,by,bz);
                    minX=Math.min(minX,xs[i]);maxX=Math.max(maxX,xs[i]);
                    minY=Math.min(minY,ys[i]);maxY=Math.max(maxY,ys[i]);
                    minZ=Math.min(minZ,zs[i]);maxZ=Math.max(maxZ,zs[i]);
                }
                long w=(long)maxX-minX+1,h=(long)maxY-minY+1,d=(long)maxZ-minZ+1;
                if(w<=65536 && h<=65536 && d<=65536 && w*h*d<=Math.min(65536L,16L*n)) {
                    src.beginVolume(new TerrainNoise.Volume((int)w,(int)h,(int)d,minX,minY,minZ,1,1,1));
                    filled=true;
                }
            }

            @Override public float inVolume(int x,int y,int z) {
                if(output==null) return sample(x,y,z);
                long ix=(long)x-output.x(),iy=(long)y-output.y(),iz=(long)z-output.z();
                if(ix<0||iy<0||iz<0||ix%output.stepX()!=0||iy%output.stepY()!=0||iz%output.stepZ()!=0
                        ||ix/output.stepX()>=output.width()||iy/output.stepY()>=output.height()||iz/output.stepZ()>=output.depth())
                    return sample(x,y,z);
                if(constant) return src.inVolume(x+(int)(float)cx,y+(int)(float)cy,z+(int)(float)cz);
                int i=(int)((iz/output.stepZ()*output.width()+ix/output.stepX())*output.height()+iy/output.stepY());
                return filled?src.inVolume(xs[i],ys[i],zs[i]):src.sample(xs[i],ys[i],zs[i]);
            }
        });
    }

    static DirectDensitySlice.Root findTop(DirectDensitySlice.Root density, DirectDensitySlice.Root upper,
                                           int lower, int cell) {
        if (cell <= 0) throw new IllegalArgumentException("positive surface cell height required");
        var upperRange=upper.range();
        TerrainNoise.Range range=upperRange==null?null:new TerrainNoise.Range(lower,Math.max((float)lower,upperRange.max()));
        return projectUniformAxes(new DirectDensitySlice.Root((density.axes()|upper.axes())&~2,range,new DirectDensitySlice.Sampler() {
            @Override public float sample(int x,int y,int z) {
                return search(x,z,upper.sampler().sample(x,y,z));
            }

            @Override public void beginVolume(TerrainNoise.Volume volume) {
                if(volume.height()!=1) throw new IllegalArgumentException("Cannot sample with sizeY="+volume.height());
                upper.sampler().beginVolume(volume);
            }

            @Override public float inVolume(int x,int y,int z) {
                return search(x,z,upper.sampler().inVolume(x,y,z));
            }

            private float search(int x,int z,float upperY) {
                int top=(int)Math.floor((double)(upperY/(float)cell))*cell;
                if(top<=lower) return lower;
                long steps=((long)top-lower)/cell+1;
                if(steps>2_000_000) throw new IllegalArgumentException("surface search exceeds limit");
                for(long at=top;at>=lower;at-=cell)
                    if(density.sampler().sample(x,(int)at,z)>0) return (float)at;
                return lower;
            }
        }));
    }

    static DirectDensitySlice.Root cache(DirectDensitySlice.Root child) {
        return projectUniformAxes(new DirectDensitySlice.Root(child.axes(), child.range(), new DirectDensitySlice.Sampler() {
            private long key;
            private float held = Float.NaN;
            private TerrainNoise.Volume volume;
            private float[] values;

            private int index(int x, int y, int z) {
                if (volume == null) return -1;
                long dx = (long) x - volume.x(), dy = (long) y - volume.y(), dz = (long) z - volume.z();
                if (dx < 0 || dy < 0 || dz < 0 || dx % volume.stepX() != 0
                        || dy % volume.stepY() != 0 || dz % volume.stepZ() != 0) return -1;
                dx /= volume.stepX(); dy /= volume.stepY(); dz /= volume.stepZ();
                if (dx >= volume.width() || dy >= volume.height() || dz >= volume.depth()) return -1;
                return (int) ((dz * volume.width() + dx) * volume.height() + dy);
            }

            @Override public float sample(int x, int y, int z) {
                long k = ((long) x & 0x3ffffffL) << 38 | ((long) z & 0x3ffffffL) << 12 | (y & 0xfffL);
                if (key == k && !Float.isNaN(held)) return held;
                int i = index(x, y, z);
                if (i >= 0) return values[i];
                key = k;
                return held = child.sampler().sample(x, y, z);
            }

            @Override public void beginVolume(TerrainNoise.Volume next) {
                if(next.equals(volume)) return;
                volume = next;
                values = new float[next.size()];
                child.sampler().beginVolume(next);
                int i = 0;
                for (int z = 0; z < next.depth(); z++) for (int x = 0; x < next.width(); x++)
                    for (int y = 0; y < next.height(); y++)
                        values[i++] = child.sampler().inVolume(next.x() + x * next.stepX(),
                                next.y() + y * next.stepY(), next.z() + z * next.stepZ());
            }

            @Override public float inVolume(int x, int y, int z) {
                int i = index(x, y, z);
                return i >= 0 ? values[i] : sample(x, y, z);
            }
        }));
    }

    private enum Mode {
        NEAREST(1, 0, true), LINEAR(2, 0, true), COSINE(2, 0, true),
        CUBIC(4, 1, true), BSPLINE(4, 1, false);
        final int count, before;
        final boolean vertex;
        Mode(int count, int before, boolean vertex) { this.count=count; this.before=before; this.vertex=vertex; }
        float[] weights(float a) {
            float a2=a*a, a3=a*a*a;
            return switch (this) {
                case NEAREST -> new float[]{1};
                case LINEAR -> new float[]{1-a,a};
                case COSINE -> {
                    float t=-(EnvironmentEasing.cos(3.1415927f*a)-1f)/2f;
                    yield new float[]{1-t,t};
                }
                case CUBIC -> new float[]{-0.5f*a3+a2-0.5f*a,1.5f*a3-2.5f*a2+1,
                        -1.5f*a3+2*a2+0.5f*a,0.5f*a3-0.5f*a2};
                case BSPLINE -> {
                    float om=1-a;
                    yield new float[]{om*om*om/6,(3*a3-6*a2+4)/6,(-3*a3+3*a2+3*a+1)/6,a3/6};
                }
            };
        }
    }

    private record Axis(Mode mode, int cell) {
        static Axis read(Object raw) {
            if (!(raw instanceof Map<?,?> m) || !(m.get("mode") instanceof String name))
                throw new IllegalArgumentException("expected density upscale axis");
            Mode mode = switch (name) {
                case "nearest_neighbor" -> Mode.NEAREST;
                case "interpolate_linear" -> Mode.LINEAR;
                case "interpolate_cosine" -> Mode.COSINE;
                case "interpolate_cubic" -> Mode.CUBIC;
                case "b_spline_cubic" -> Mode.BSPLINE;
                default -> throw new UnsupportedOperationException("unknown upscale mode");
            };
            int size=DirectDensitySlice.integer(m.get("cell_size"));
            if (size < 1 || size > 1024) throw new IllegalArgumentException("invalid upscale cell");
            return new Axis(mode,size);
        }
    }

    static DirectDensitySlice.Root upscale(DirectDensitySlice.Root child, Map<?,?> node) {
        Axis ax=Axis.read(node.get("x")), ay=Axis.read(node.get("y")), az=Axis.read(node.get("z"));
        boolean nearest=ax.mode==Mode.NEAREST && ay.mode==Mode.NEAREST && az.mode==Mode.NEAREST;
        var range=child.range();
        if (!nearest) {
            range=modifyRange(range,az);
            range=modifyRange(range,ax);
            range=modifyRange(range,ay);
        }
        return projectUniformAxes(new DirectDensitySlice.Root(child.axes(),range,new UpscaleSampler(child.sampler(),ax,ay,az)));
    }

    static DirectDensitySlice.Root projectUniformAxes(DirectDensitySlice.Root root) {
        // Slice uniform coordinates before entering the point or volume sampler.
        if((root.axes()&1)==0) root=DensityAxisSlice.Axis.X.compile(root,0);
        if((root.axes()&4)==0) root=DensityAxisSlice.Axis.Z.compile(root,0);
        if((root.axes()&2)==0) root=DensityAxisSlice.Axis.Y.compile(root,0);
        return root;
    }

    private record AxisPlan(Mode mode,int cell,int stride,int firstSample,int samples,int sampleStep) {
        static AxisPlan read(Axis axis,int min,int size,int step) {
            int outputStep=size==1?axis.cell:step;
            int max=min+(size-1)*outputStep;
            if(outputStep%axis.cell==0&&Math.floorMod(min,axis.cell)==0&&axis.mode.vertex)
                return new AxisPlan(Mode.NEAREST,1,outputStep,min,size,outputStep);
            if(axis.cell%outputStep!=0) return null;
            int first=Math.floorDiv(min,axis.cell),last=Math.floorDiv(max,axis.cell);
            if(size!=1&&(first*axis.cell-min)%outputStep!=0) return null;
            int start=first-axis.mode.before;
            int trim=axis.mode.vertex&&Math.floorMod(max,axis.cell)==0?1:0;
            int end=last+Math.max(axis.mode.count-axis.mode.before-1-trim,0);
            return new AxisPlan(axis.mode,axis.cell,size==1?1:outputStep,start*axis.cell,end-start+1,axis.cell);
        }

        int index(int block,int at) {
            if(cell==1&&sampleStep!=1) return (block-firstSample)/sampleStep;
            int first=Math.floorDiv(block,cell)*cell-mode.before*cell;
            return Math.min((first-firstSample)/sampleStep+at,samples-1);
        }

        int residue(int block) { return Math.floorMod(block,cell)/stride; }
        int cellSteps() { return Math.max(1,cell/stride); }
        float[] weights(int block) {return mode.weights((float)residue(block)/cellSteps());}
    }

    private static final class UpscaleSampler implements DirectDensitySlice.Sampler {
        final DirectDensitySlice.Sampler child;
        final Axis ax,ay,az;
        AxisPlan px,py,pz;
        TerrainNoise.Volume output,nearestGrid;
        float[] cells;

        UpscaleSampler(DirectDensitySlice.Sampler child,Axis ax,Axis ay,Axis az) {
            this.child=child;this.ax=ax;this.ay=ay;this.az=az;
        }

        @Override public float sample(int x,int y,int z) {
            int rx=Math.floorMod(x,ax.cell),ry=Math.floorMod(y,ay.cell),rz=Math.floorMod(z,az.cell);
            if(ax.mode==Mode.NEAREST&&ay.mode==Mode.NEAREST&&az.mode==Mode.NEAREST)
                return child.sample(x-rx,y-ry,z-rz);
            if(rx==0&&ry==0&&rz==0&&ax.mode.vertex&&ay.mode.vertex&&az.mode.vertex)
                return child.sample(x,y,z);
            float[] wx=ax.mode.weights((float)rx/ax.cell),wy=ay.mode.weights((float)ry/ay.cell),
                    wz=az.mode.weights((float)rz/az.cell);
            int bx=x-rx-ax.mode.before*ax.cell,by=y-ry-ay.mode.before*ay.cell,bz=z-rz-az.mode.before*az.cell;
            var lattice=new TerrainNoise.Volume(wx.length,wy.length,wz.length,bx,by,bz,ax.cell,ay.cell,az.cell);
            child.beginVolume(lattice);
            var samples=new float[lattice.size()];
            int at=0;
            for(int k=0;k<wz.length;k++) for(int i=0;i<wx.length;i++) for(int j=0;j<wy.length;j++)
                samples[at++]=child.inVolume(bx+i*ax.cell,by+j*ay.cell,bz+k*az.cell);
            float[] alongY=new float[wy.length];
            for(int j=0;j<wy.length;j++) {
                float[] alongZ=new float[wz.length];
                for(int k=0;k<wz.length;k++) {
                    float[] alongX=new float[wx.length];
                    for(int i=0;i<wx.length;i++) alongX[i]=samples[(k*wx.length+i)*wy.length+j];
                    alongZ[k]=dot(wx,alongX);
                }
                alongY[j]=dot(wz,alongZ);
            }
            return dot(wy,alongY);
        }

        @Override public void beginVolume(TerrainNoise.Volume volume) {
            output=null;cells=null;nearestGrid=null;
            if(ax.mode==Mode.NEAREST && ay.mode==Mode.NEAREST && az.mode==Mode.NEAREST) {
                nearestGrid=nearestCells(volume);
                if(nearestGrid!=null) {
                    fillCells(nearestGrid);
                    output=volume;
                    return;
                }
            }
            px=AxisPlan.read(ax,volume.x(),volume.width(),volume.stepX());
            py=AxisPlan.read(ay,volume.y(),volume.height(),volume.stepY());
            pz=AxisPlan.read(az,volume.z(),volume.depth(),volume.stepZ());
            if(px==null||py==null||pz==null) {
                // Upscale the dense span and take only the requested coordinates.
                px=AxisPlan.read(ax,volume.x(),span(volume.width(),volume.stepX()),1);
                py=AxisPlan.read(ay,volume.y(),span(volume.height(),volume.stepY()),1);
                pz=AxisPlan.read(az,volume.z(),span(volume.depth(),volume.stepZ()),1);
            }
            var samples=new TerrainNoise.Volume(px.samples,py.samples,pz.samples,px.firstSample,py.firstSample,pz.firstSample,
                    px.sampleStep,py.sampleStep,pz.sampleStep);
            fillCells(samples);
            output=volume;
        }

        private void fillCells(TerrainNoise.Volume samples) {
            child.beginVolume(samples);
            cells=new float[samples.size()];
            int at=0;
            for(int z=0;z<samples.depth();z++) for(int x=0;x<samples.width();x++) for(int y=0;y<samples.height();y++)
                cells[at++]=child.inVolume(samples.x()+x*samples.stepX(),samples.y()+y*samples.stepY(),samples.z()+z*samples.stepZ());
        }

        // Compiled nearest-neighbor volume (op 32): sample each input cell once, without interpolation.
        private TerrainNoise.Volume nearestCells(TerrainNoise.Volume v) {
            long x1=v.x()+(v.width()-1L)*v.stepX(), y1=v.y()+(v.height()-1L)*v.stepY(),
                    z1=v.z()+(v.depth()-1L)*v.stepZ();
            if(x1>Integer.MAX_VALUE || y1>Integer.MAX_VALUE || z1>Integer.MAX_VALUE) return null;
            if(onGrid(v.x(),v.width(),v.stepX(),ax.cell) && onGrid(v.y(),v.height(),v.stepY(),ay.cell)
                    && onGrid(v.z(),v.depth(),v.stepZ(),az.cell)) return v;
            long qx=Math.floorDiv(v.x(),ax.cell),qy=Math.floorDiv(v.y(),ay.cell),qz=Math.floorDiv(v.z(),az.cell);
            long w=Math.floorDiv(x1,ax.cell)-qx+1,h=Math.floorDiv(y1,ay.cell)-qy+1,d=Math.floorDiv(z1,az.cell)-qz+1;
            if(qx*ax.cell<Integer.MIN_VALUE || qy*ay.cell<Integer.MIN_VALUE || qz*az.cell<Integer.MIN_VALUE
                    || w>65536 || h>65536 || d>65536 || w*h*d>65536) return null;
            return new TerrainNoise.Volume((int)w,(int)h,(int)d,(int)(qx*ax.cell),(int)(qy*ay.cell),(int)(qz*az.cell),
                    ax.cell,ay.cell,az.cell);
        }

        private static boolean onGrid(int min,int count,int step,int cell) {
            return min%cell==0 && (count==1 || step%cell==0);
        }

        @Override public float inVolume(int x,int y,int z) {
            if(output==null||!inside(x,output.x(),output.width(),output.stepX())
                    ||!inside(y,output.y(),output.height(),output.stepY())||!inside(z,output.z(),output.depth(),output.stepZ()))
                return sample(x,y,z);
            if(nearestGrid!=null) {
                int ix=(int)(((long)x-nearestGrid.x())/nearestGrid.stepX());
                int iy=(int)(((long)y-nearestGrid.y())/nearestGrid.stepY());
                int iz=(int)(((long)z-nearestGrid.z())/nearestGrid.stepZ());
                return cells[(iz*nearestGrid.width()+ix)*nearestGrid.height()+iy];
            }
            float[] wx=px.weights(x),wy=py.weights(y),wz=pz.weights(z);
            float[] alongY=new float[wy.length];
            for(int j=0;j<wy.length;j++) {
                int sy=py.index(y,j);
                float[] alongZ=new float[wz.length];
                for(int k=0;k<wz.length;k++) {
                    int sz=pz.index(z,k);
                    float[] alongX=new float[wx.length];
                    for(int i=0;i<wx.length;i++) alongX[i]=cells[(sz*px.samples+px.index(x,i))*py.samples+sy];
                    alongZ[k]=dot(wx,alongX);
                }
                alongY[j]=pz.mode==Mode.LINEAR&&py.mode==Mode.NEAREST
                        ?linearFill(alongZ,pz,z):dot(wz,alongZ);
            }
            return py.mode==Mode.LINEAR?linearFill(alongY,py,y):dot(wy,alongY);
        }

        private static int span(int size,int step) { return Math.addExact(Math.multiplyExact(size-1,step),1); }

        private static boolean inside(int at,int min,int count,int step) {
            long d=(long)at-min;
            return d>=0&&d%step==0&&d/step<count;
        }

        private static float linearFill(float[] line,AxisPlan plan,int at) {
            // Bulk upscaling increments from the first sample; point sampling uses the two weights.
            float delta=(line[1]-line[0])*(1f/plan.cellSteps());
            return line[0]+delta*(float)plan.residue(at);
        }
    }

    private static TerrainNoise.Range modifyRange(TerrainNoise.Range range,Axis axis) {
        if (range==null) return null;
        float lo=Float.POSITIVE_INFINITY,hi=Float.NEGATIVE_INFINITY;
        for (int i=0;i<axis.cell;i++) {
            var weights=axis.mode.weights((float)i/axis.cell);
            TerrainNoise.Range sum=new TerrainNoise.Range(0,0);
            for (float weight:weights) {
                var term=DensityBinary.MUL.range(new TerrainNoise.Range(weight,weight),range);
                sum=DensityBinary.ADD.range(sum,term);
            }
            if (sum!=null) {lo=Math.min(lo,sum.min());hi=Math.max(hi,sum.max());}
        }
        return hi<lo?null:DensityUnary.bounds(lo,hi);
    }

    private static float dot(float[] w,float[] values) {
        if (w.length==1) return values[0];
        float sum=w[0]*values[0]+w[1]*values[1];
        for (int i=2;i<w.length;i++) sum+=w[i]*values[i];
        return sum;
    }
}
