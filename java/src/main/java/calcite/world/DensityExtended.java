package calcite.world;

import java.util.Map;

/** Detached density transforms without a world blender or structure context. */
final class DensityExtended {
    private DensityExtended() {}

    static DirectDensitySlice.Root warp(DirectDensitySlice.Root value, DirectDensitySlice.Root dx,
                                        DirectDensitySlice.Root dy, DirectDensitySlice.Root dz, boolean hasY) {
        boolean flat = !hasY && (value.axes() & 2) == 0;
        int axes = value.axes() | dx.axes() | dy.axes() | dz.axes();
        return new DirectDensitySlice.Root(axes, value.range(), (x, y, z) -> {
            int a = (int) dx.sampler().sample(x, y, z);
            int b = (int) dy.sampler().sample(x, y, z);
            int c = (int) dz.sampler().sample(x, y, z);
            return value.sampler().sample(x + a, flat ? 0 : y + b, z + c);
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

    private static DirectDensitySlice.Root projectUniformAxes(DirectDensitySlice.Root root) {
        // A uniform axis is sliced before interpolation, not averaged over equal coefficients.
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
        TerrainNoise.Volume output;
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
            output=null;cells=null;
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
            child.beginVolume(samples);
            cells=new float[samples.size()];
            int at=0;
            for(int z=0;z<samples.depth();z++) for(int x=0;x<samples.width();x++) for(int y=0;y<samples.height();y++)
                cells[at++]=child.inVolume(samples.x()+x*samples.stepX(),samples.y()+y*samples.stepY(),samples.z()+z*samples.stepZ());
            output=volume;
        }

        @Override public float inVolume(int x,int y,int z) {
            if(output==null||!inside(x,output.x(),output.width(),output.stepX())
                    ||!inside(y,output.y(),output.height(),output.stepY())||!inside(z,output.z(),output.depth(),output.stepZ()))
                return sample(x,y,z);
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
