package calcite.world;

/** Inert stock source assembly of native gpu_program.translate/filler.
 * The templates retain original mathematical C spelling; no driver,
 * compilation, executable, installed program, or runtime admission. */
final class NativeStockProgramText {
    private NativeStockProgramText(){}
    private static int bit(boolean v){return v?1:0;}

    static String emit(NativeTerrainCorners.Layout grid,NativeTerrainFill.Layout fill,
                       NativeNoiseLayers.Mapping layers,NativeStockCornerText.Generated lowered,
                       String blocks,int sea,boolean fluidLava,boolean fluidWater,boolean fluidAir,
                       boolean legacy,boolean islands) {
        boolean layered=fill.cellCount()>0;
        if(lowered.aquifer().size()!=(layered?6:0))
            throw new IllegalArgumentException("stock source aquifer functions differ");
        int fluid=fluidAir?0:fluidLava?3:2;
        var out=prefix(grid,fill.end(),layers,lowered,islands);
        out.append("#define UPS ").append((grid.height()+15)/16).append("\n#define SEA (").append(sea)
            .append(")\n#define FLUID ").append(fluid).append("\n#define LAVA 3\n#define STATES_AT ")
            .append(fill.states()).append('\n').append(DOWN).append(FLUIDS);
        if(layered){
            int guard=fluidLava?sea:Math.min(-54,sea),gy=Math.floorDiv(grid.low()+1,12)-1;
            out.append("#define FLUID_LAVA ").append(bit(fluidLava)).append("\n#define FLUID_WATER ").append(bit(fluidWater))
                .append("\n#define FLUID_AIR ").append(bit(fluidAir)).append("\n#define GUARD (").append(guard)
                .append(")\n#define NOWHERE (-32512)\n#define LX 27\n#define LZ 19\n#define GYMIN (").append(gy)
                .append(")\n#define CELLS ").append(fill.cellCount()).append("\n#define CELLS_AT ").append(fill.cells())
                .append("\n#define LEGACY ").append(bit(legacy))
                .append("\nint fdiv(int a,int b){ int q=a/b; return (a%b!=0&&((a<0)!=(b<0)))?q-1:q; }\n");
            for(String function:lowered.aquifer())out.append(function).append('\n');
            out.append(AQUIFER);
        }
        return out.append(blocks).toString();
    }

    /** No fill facts: native translate only describes corner words. */
    static String emitCorners(NativeTerrainCorners.Layout grid,NativeNoiseLayers.Mapping layers,
                              NativeStockCornerText.Generated lowered,boolean islands){
        if(!lowered.aquifer().isEmpty())throw new IllegalArgumentException("corner-only source has fill functions");
        var out=prefix(grid,grid.words(),layers,lowered,islands);
        return out.substring(0,out.length()-1);
    }

    private static StringBuilder prefix(NativeTerrainCorners.Layout grid,int stride,NativeNoiseLayers.Mapping layers,
                                         NativeStockCornerText.Generated lowered,boolean islands){
        var out=new StringBuilder();
        out.append("#define NX ").append(grid.across()).append("\n#define NY ").append(grid.up())
            .append("\n#define NVL ").append(layers.tableCount()).append("\n#define STEP ").append(grid.xz())
            .append("\n#define RISE ").append(grid.ys()).append("\n#define MINY (").append(grid.floorY())
            .append(")\n#define STRIDE ").append(stride).append('\n');
        out.append(HEAD);
        if(islands)out.append(ISLANDS);
        out.append(TABLES).append(lowered.curves()).append(lowered.kernels());
        return out;
    }

    // Verbatim stock templates from pinned native gpu_program.calx at 0a957126.
    // Java text blocks remove indentation and retain their terminating newline.
    private static final String HEAD="""
            #pragma OPENCL EXTENSION cl_khr_fp64 : enable
            #pragma OPENCL FP_CONTRACT OFF
            /* What's called from many places is kept a call: writing it out in each takes a driver ten times as long. */
            #define CALLED __attribute__((__noinline__))
            constant float GX[16]={1,-1,1,-1,1,-1,1,-1,0,0,0,0,1,0,-1,0};
            constant float GY[16]={1,1,-1,-1,0,0,0,0,1,-1,1,-1,1,-1,1,-1};
            constant float GZ[16]={0,0,0,0,1,1,-1,-1,1,1,-1,-1,0,1,0,-1};
            float sm5(float x){ return x*x*x*(x*(x*6.0f-15.0f)+10.0f); }
            float lp(float a,float p,float q){ return p+a*(q-p); }
            float jmin(float a,float b){ return isnan(a)?a:(isnan(b)?b:(a<b?a:(b<a?b:(a==0.0f?as_float(as_uint(a)|as_uint(b)):a)))); }
            float jmax(float a,float b){ return isnan(a)?a:(isnan(b)?b:(a>b?a:(b>a?b:(a==0.0f?as_float(as_uint(a)&as_uint(b)):a)))); }
            float jclamp(float v,float l,float h){ return v<l?l:jmin(v,h); }
            float squeeze(float x){ float c=jclamp(x,-1.0f,1.0f); return c/2.0f-c*c*c/24.0f; }
            int fmodi(int a,int b){ int r=a%b; return (r!=0&&((r<0)!=(b<0)))?r+b:r; }
            float cell(global const uchar*p,int x,int y,int z,float rx,float ry,float rz,float sy){
              int x0=p[x&255],x1=p[(x+1)&255],a=p[(x0+y)&255],b=p[(x0+y+1)&255],e=p[(x1+y)&255],f=p[(x1+y+1)&255];
              int g0=p[(a+z)&255]&15,g1=p[(e+z)&255]&15,g2=p[(b+z)&255]&15,g3=p[(f+z)&255]&15;
              int g4=p[(a+z+1)&255]&15,g5=p[(e+z+1)&255]&15,g6=p[(b+z+1)&255]&15,g7=p[(f+z+1)&255]&15;
              float X=rx-1.0f,Y=ry-1.0f,Z=rz-1.0f;
              float d0=(GX[g0]*rx+GY[g0]*ry)+GZ[g0]*rz,d1=(GX[g1]*X+GY[g1]*ry)+GZ[g1]*rz;
              float d2=(GX[g2]*rx+GY[g2]*Y)+GZ[g2]*rz,d3=(GX[g3]*X+GY[g3]*Y)+GZ[g3]*rz;
              float d4=(GX[g4]*rx+GY[g4]*ry)+GZ[g4]*Z,d5=(GX[g5]*X+GY[g5]*ry)+GZ[g5]*Z;
              float d6=(GX[g6]*rx+GY[g6]*Y)+GZ[g6]*Z,d7=(GX[g7]*X+GY[g7]*Y)+GZ[g7]*Z;
              float ax=sm5(rx),ay=sm5(sy),az=sm5(rz);
              return lp(az,lp(ay,lp(ax,d0,d1),lp(ax,d2,d3)),lp(ay,lp(ax,d4,d5),lp(ax,d6,d7)));
            }
            double wr(double x){ return (x>=-16777215.999999998&&x<16777215.999999998)?x:x-floor(x/33554432.0+0.5)*33554432.0; }
            double smear(double o,double r,double fudge){
              if(fudge==0.0) return r;
              double lim=(o>=0.0&&o<r)?o:r; return r-floor(lim/fudge+(double)1.0e-7f)*fudge; }
            float layer(global const uchar*perm,global const double*q,double px,double py,double pz){
              double x=wr(px)+q[0],y=wr(py)+q[1],z=wr(pz)+q[2],fx=floor(x),fy=floor(y),fz=floor(z),r=y-fy;
              return cell(perm,(int)fx,(int)fy,(int)fz,convert_float_rte(x-fx),convert_float_rte(smear(py,r,q[5])),convert_float_rte(z-fz),convert_float_rte(r)); }
            /* A noise at a point given in doubles, and at a block with its scales, which rounds otherwise. */
            CALLED float npt(global const uchar*perm,global const double*lay,int s,int n,double px,double py,double pz){
              float v=0.0f;
              for(int l=s;l<s+n;l++){ global const double*q=lay+l*8; v+=(float)q[4]*layer(perm+l*256,q,px*q[3],py*q[3],pz*q[3]); }
              return v; }
            CALLED float nbl(global const uchar*perm,global const double*lay,int s,int n,int bx,int by,int bz,double xz,double ys){
              float v=0.0f;
              for(int l=s;l<s+n;l++){ global const double*q=lay+l*8; double k=xz*q[3]; v+=(float)q[4]*layer(perm+l*256,q,(double)bx*k,(double)by*(ys*q[3]),(double)bz*k); }
              return v; }
            """;

    private static final String ISLANDS="""
            constant double SX[12]={1,-1,1,-1,1,-1,1,-1,0,0,0,0};
            constant double SY[12]={1,1,-1,-1,0,0,0,0,1,-1,1,-1};
            double corner2(double a,double b,int g){ double t=0.5-a*a-b*b; if(t<0.0) return 0.0; t=t*t; return t*t*(SX[g]*a+SY[g]*b); }
            float simplex2(global const uchar*p,double ox,double oy,double x,double y){
              double g2=0.21132486540518713,u=x+ox,v=y+oy,s=(u+v)*0.3660254037844386;
              int i=(int)floor(u+s),j=(int)floor(v+s);
              double t=(double)(i+j)*g2,x0=u-((double)i-t),y0=v-((double)j-t);
              int i1=x0>y0?1:0,j1=1-i1,ii=i&255,jj=j&255;
              double x1=x0-(double)i1+g2,y1=y0-(double)j1+g2,x2=x0-1.0+2.0*g2,y2=y0-1.0+2.0*g2;
              int a=p[(ii+p[jj])&255]%12,b=p[(ii+i1+p[(jj+j1)&255])&255]%12,c=p[(ii+1+p[(jj+1)&255])&255]%12;
              return convert_float_rte(70.0*(corner2(x0,y0,a)+corner2(x1,y1,b)+corner2(x2,y2,c))); }
            float islands(global const uchar*p,global const double*q,int bx,int bz){
              int sx=bx/8,sz=bz/8,cx=sx/2,cz=sz/2,ux=sx%2,uz=sz%2; float most=-100.0f;
              for(int xo=-12;xo<13;xo++) for(int zo=-12;zo<13;zo++){
                long tx=cx+xo,tz=cz+zo;
                if(tx*tx+tz*tz>4096L&&simplex2(p,q[0],q[1],(double)tx,(double)tz)<-0.9f){
                  float size=fmod(fabs((float)tx)*3439.0f+fabs((float)tz)*147.0f,13.0f)+9.0f,xd=(float)(ux-xo*2),zd=(float)(uz-zo*2);
                  float nd=jclamp(100.0f-convert_float_rte(sqrt((double)(xd*xd+zd*zd)))*size,-100.0f,80.0f); most=jmax(most,nd); } }
              return (most-8.0f)/128.0f; }
            """;

    private static final String TABLES="""
            /* A noise over the box of corners: each axis's cells and fractions were worked out before. */
            CALLED float nv(global const uchar*perm,global const float*amp,global const int*pl,global const int*cxz,global const float*fxz,global const int*cy,global const float2*fy,int s,int n,int ix,int iy,int iz){
              float v=0.0f;
              for(int l=s;l<s+n;l++){ int k=l*2*NX,m=l*NY+iy; v+=amp[l]*cell(perm+pl[l]*256,cxz[k+ix],cy[m],cxz[k+NX+iz],fxz[k+ix],fy[m].x,fxz[k+NX+iz],fy[m].y); }
              return v; }
            kernel void axes(global const double*lay,global const int*pl,global const double2*sc,global const int*chunks,global int*cxz,global float*fxz){
              int l=get_global_id(0),c=get_global_id(1),k=(c*NVL+l)*2*NX; global const double*q=lay+pl[l]*8;
              for(int a=0;a<2;a++) for(int i=0;i<NX;i++){ double v=wr((double)(chunks[c*2+a]*16+i*STEP)*sc[l].x)+q[a*2],f=floor(v); cxz[k+a*NX+i]=(int)f; fxz[k+a*NX+i]=convert_float_rte(v-f); }
            }
            kernel void axisy(global const double*lay,global const int*pl,global const double2*sc,global int*cy,global float2*fy){
              int l=get_global_id(0),i=get_global_id(1); global const double*q=lay+pl[l]*8; double o=(double)(MINY+i*RISE)*sc[l].y,y=wr(o)+q[1],f=floor(y),r=y-f;
              cy[l*NY+i]=(int)f; fy[l*NY+i]=(float2)(convert_float_rte(smear(o,r,q[5])),convert_float_rte(r));
            }
            """;

    private static final String DOWN="""
            int down(double v){ double f=floor(v); return isnan(f)?0:(f>=2147483647.0?2147483647:(f<=-2147483648.0?(-2147483647-1):(int)f)); }
            """;

    private static final String FLUIDS="""
            int2 everywhere(int y){ return y<min(-54,SEA)?(int2)(-54,LAVA):(int2)(SEA,FLUID); }
            int fluid_at(int2 s,int y){ return y<s.x?s.y:0; }
            """;

    private static final String AQUIFER="""
            ulong place_seed(int x,int y,int z){ ulong s=(ulong)(long)(int)((uint)x*3129871u)^((ulong)(long)z*116129781UL)^(ulong)(long)y; s=s*s*42317861UL+s*11UL; return (ulong)((long)s>>16); }
            /* A height as `BlockPos.asLong` keeps it, in 12 bits: 2048 is -2048. */
            int packed(int y){ return (int)((uint)y<<20)>>20; }
            #if LEGACY
            int below(ulong*s,int n){ for(;;){ *s=(*s*0x5DEECE66DUL+11UL)&0xFFFFFFFFFFFFUL; int v=(int)(*s>>17),r=v%n; if((uint)v-(uint)r+(uint)(n-1)<0x80000000u) return r; } }
            int4 cell_place(global const ulong*seed,int gx,int gy,int gz){ ulong s=((place_seed(gx,gy,gz)^seed[0])^0x5DEECE66DUL)&0xFFFFFFFFFFFFUL; int a=below(&s,10),b=below(&s,9),c=below(&s,10); return (int4)(gx*16+a,packed(gy*12+b),gz*16+c,0); }
            #else
            ulong step2(ulong*s){ ulong a=s[0],b=s[1],r=rotate(a+b,17UL)+a; b^=a; s[0]=rotate(a,49UL)^b^(b<<21); s[1]=rotate(b,28UL); return r; }
            int below(ulong*s,uint n){ ulong v=(ulong)(uint)step2(s)*n; uint l=(uint)v; if(l<n){ uint from=(0u-n)%n; while(l<from){ v=(ulong)(uint)step2(s)*n; l=(uint)v; } } return (int)(v>>32); }
            int4 cell_place(global const ulong*seed,int gx,int gy,int gz){ ulong s[2]={place_seed(gx,gy,gz)^seed[0],seed[1]}; if((s[0]|s[1])==0UL){ s[0]=0x9E3779B97F4A7C15UL; s[1]=0x6A09E667F3BCC909UL; }
              int a=below(s,10u),b=below(s,9u),c=below(s,10u); return (int4)(gx*16+a,packed(gy*12+b),gz*16+c,0); }
            #endif
            int is_lava(int c){ return c==LAVA||(FLUID_LAVA&&c==FLUID); }
            int is_water(int c){ return FLUID_WATER&&c==FLUID; }
            int is_air(int c){ return c==0||(FLUID_AIR&&c==FLUID); }
            constant int NEAR[26]={0,0,-2,-1,-1,-1,0,-1,1,-1,-3,0,-2,0,-1,0,1,0,-2,1,-1,1,0,1,1,1};
            kernel void levels(global const uchar*perm,global const double*lay,global const int*chunks,global int*lv){
              int i=get_global_id(0),c=get_global_id(1); lv[c*LX*LZ+i]=surface_level(perm,lay,chunks[c*2]*16-64+(i%LX)*4,chunks[c*2+1]*16-32+(i/LX)*4); }
            /* What's `level` below is the least surface about the cell, from which its own is found. */
            int2 cell_fluid(global const uchar*perm,global const double*lay,global const int*lv,int qx,int qz,int x,int y,int z){
              int2 g=everywhere(y); int least=2147483647,top=y+12,bottom=y-12,under=0;
              for(int i=0;i<13;i++){
                int ox=NEAR[i*2],oz=NEAR[i*2+1],level=lv[(((z+oz*16)>>2)-qz)*LX+((x+ox*16)>>2)-qx],over=level+8,start=ox==0&&oz==0;
                if(start&&bottom>over) return g;
                if(top>over||start){ int2 s=everywhere(over); if(!is_air(fluid_at(s,over))){ if(start) under=1; if(top>over) return s; } }
                least=min(least,level);
              }
              double part=-1.0,full=-1.0;
              if(!((double)exclusion(perm,lay,x,y,z)>0.0)){
                double k=0.0; if(under){ double t=(double)(least+8-y)/64.0; k=t<0.0?1.0:(t>1.0?0.0:1.0+t*-1.0); }
                double n=(double)flooded(perm,lay,x,y,z); n=n<-1.0?-1.0:(n>1.0?1.0:n);
                double t=(k-1.0)/(0.0-1.0); part=n-(-0.8+t*(0.4- -0.8)); full=n-(-0.3+t*(0.8- -0.3));
              }
              int level=NOWHERE;
              if(full>0.0) level=g.x;
              else if(part>0.0){ double s=(double)(spread(perm,lay,x>>4,fdiv(y,40),z>>4)*10.0f); level=min(least,fdiv(y,40)*40+20+down(s/3.0)*3); }
              if(level<=-10&&level!=NOWHERE&&g.y!=LAVA&&fabs((double)lavas(perm,lay,x>>6,fdiv(y,40),z>>6))>0.3) return (int2)(level,LAVA);
              return (int2)(level,g.y);
            }
            kernel void cells(global const uchar*perm,global const double*lay,global const int*chunks,global const int*lv_,global int*places,global uint*res){
              int i=get_global_id(0),c=get_global_id(1),cx=chunks[c*2],cz=chunks[c*2+1]; global const int*lv=lv_+c*LX*LZ; global int*o=(global int*)(res+c*STRIDE+CELLS_AT);
              if(i==0){ int most=-2147483647-1; for(int z=4;z<15;z++) for(int x=12;x<23;x++) most=max(most,lv[z*LX+x]); o[0]=most; }
              int4 p=cell_place((global const ulong*)lay+6,cx-1+i%3,GYMIN+i/9,cz-1+(i/3)%3); int2 s=cell_fluid(perm,lay,lv,cx*4-16,cz*4-8,p.x,p.y,p.z);
              global int*q=places+(c*CELLS+i)*8; q[0]=p.x; q[1]=p.y; q[2]=p.z; q[3]=s.x; q[4]=s.y; o[1+i*2]=s.x; o[2+i*2]=s.y;
            }
            double pressure(global const uchar*perm,global const double*lay,int x,int y,int z,double*held,int2 a,int2 b){
              int t=fluid_at(a,y),u=fluid_at(b,y); if((is_lava(t)&&is_water(u))||(is_water(t)&&is_lava(u))) return 2.0;
              int d=abs(a.x-b.x); if(d==0) return 0.0;
              double over=(double)y+0.5-0.5*(double)(a.x+b.x),to=(double)d/2.0-fabs(over),g; if(over>0.0){ double m=0.0+to; g=m>0.0?m/1.5:m/2.5; } else { double m=3.0+to; g=m>0.0?m/3.0:m/10.0; }
              double n=0.0; if(!(g<-2.0)&&!(g>2.0)){ if(isnan(*held)) *held=(double)wall(perm,lay,x,y,z); n=*held; }
              return 2.0*(n+g);
            }
            double alike(int d){ return 1.0-(double)d/25.0; }
            /* The block where the density leaves none, and in `flows` whether a fluid there is at an edge. */
            int between(global const uchar*perm,global const double*lay,global const int*cl,int over,int cx,int cz,int x,int y,int z,double density,int*flows){
              if(y>over) return fluid_at(everywhere(y),y);
              if(y<GUARD) return LAVA;
              int xa=((x-5)>>4)-cx+1,za=((z-5)>>4)-cz+1,ya=fdiv(y+1,12)-GYMIN,k1=2147483647,k2=k1,k3=k1,k4=k1;
              for(int k=0;k<12;k++){
                global const int*q=cl+(((ya+(k>>1)%3-1)*3+za+(k&1))*3+xa+k/6)*8; int dx=q[0]-x,dy=q[1]-y,dz=q[2]-z,v=((dx*dx+dy*dy+dz*dz)<<4)|(15-k);
                if(v<k1){ k4=k3; k3=k2; k2=k1; k1=v; } else if(v<k2){ k4=k3; k3=k2; k2=v; } else if(v<k3){ k4=k3; k3=v; } else if(v<k4) k4=v;
              }
            #define CELL(v) cl+(((ya+((15-(v&15))>>1)%3-1)*3+za+((15-(v&15))&1))*3+xa+(15-(v&15))/6)*8+3
              int d1=k1>>4,d2=k2>>4,d3=k3>>4,d4=k4>>4; int2 s1=vload2(0,CELL(k1)); int here=fluid_at(s1,y);
              if(d2-d1>=45) return here;
              int2 s2=vload2(0,CELL(k2)); int same12=all(s1==s2);
              if(d2-d1>=25){ *flows=!same12; return here; }
              if(is_water(here)&&is_lava(fluid_at(everywhere(y-1),y-1))){ *flows=1; return here; }
              double w=alike(d2-d1),held=NAN; int2 s3=vload2(0,CELL(k3)); int same13=all(s1==s3),same23=all(s2==s3);
              if(!same12&&density+w*pressure(perm,lay,x,y,z,&held,s1,s2)>0.0) return 1;
              if(d3-d1<25&&!same13&&density+w*alike(d3-d1)*pressure(perm,lay,x,y,z,&held,s1,s3)>0.0) return 1;
              if(d3-d2<25&&!same23&&density+w*alike(d3-d2)*pressure(perm,lay,x,y,z,&held,s2,s3)>0.0) return 1;
              if(!same12||(d3-d2<45&&!same23)||(d3-d1<45&&!same13)) *flows=1;
              else if(d3-d1<45&&d4-d1<45){ int2 s4=vload2(0,CELL(k4)); *flows=!all(s1==s4); }
              return here;
            }
            """;

}
