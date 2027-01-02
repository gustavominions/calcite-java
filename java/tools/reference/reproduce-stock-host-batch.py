#!/usr/bin/env python3
"""CPU-only #1644 projection. No GPU/helper executable is loaded or used.
Usage: script native-src calx verified-fill-receipts.bin > oracle.tsv
Produce the receipts with NativeWorldgenBatchTest --receipts path.
"""
import gzip, hashlib, pathlib, struct, subprocess, sys, tempfile
native, compiler, receipt = map(pathlib.Path, sys.argv[1:])
root = pathlib.Path(__file__).resolve().parents[3]
plans = gzip.decompress((root/"java/src/test/resources/calcite/world/native-worldgen-plans-0a957126.bin.gz").read_bytes())
assert hashlib.sha256(plans).hexdigest() == "fa624b259a2ebdde1ff06eb4bb1f69e195a8cbaf79258a09a6edfe4de57e1134"
inputs = receipt.read_bytes()  # 14 earlier native cross-consumed raw fills
assert hashlib.sha256(inputs).hexdigest() == "a54e988792a9f79ad076185cdb3dd9773e1e9d1374f92d33d16224930b857411"
helper = (native/"src/gpu/helper.calx").read_text()
plan = (native/"src/gpu/plan.calx").read_text()
def body(source, signature):
    i=source.index(signature)
    return source[i:source.index("\n}",i)+2]
class Cursor:
    def __init__(self,b): self.b=b; self.i=0
    def count(self):
        v,=struct.unpack_from("<I",self.b,self.i); self.i+=4; return v
    def blob(self):
        n=self.count(); v=self.b[self.i:self.i+n]; self.i+=n; assert len(v)==n; return v
    def counts(self): return [self.count() for _ in range(self.count())]
def nums(seq): return "["+",".join(str(v)+"usize" for v in seq)+"]"
s=Cursor(plans); statements=[]
for j in range(7):
    name=s.blob().decode()
    for _ in range(6): s.count()
    s.counts()
    for _ in range(6): s.count()
    r=Cursor(s.blob()); r.blob();r.blob();r.count()
    sizes=[len(r.blob()) for _ in range(r.count())]
    once,each=r.counts(),r.counts()
    passes=[]
    for _ in range(r.count()):
        kernel=r.blob().decode(); items,one=r.count(),r.count(); args=r.counts()
        passes.append(f'P {{ name: String("{kernel}"), items:{items}usize, once:{one}usize, args:{nums(args)} }}')
    out=r.counts(); most=r.count()
    assert len(out)==1 and r.i==len(r.b)
    statements.append(f'geometry(String("{name}"),{nums(sizes)},{nums(once)},{nums(each)},[{",".join(passes)}],{out[0]}usize,{most}usize)')
assert s.i==len(s.b)
program='''
module stock_host_batch_projection
import std.io.{read_exact}
const SUMS:usize=64
struct P { name:String, items:usize, once:usize, args:List<usize> }
fn csv(args:List<usize>)->String{
    var a=List<String>()
    for v in args { a.push("{v}") }
    return a.join(",")
}
fn launches(what:String,ps:List<P>,begin:usize,end:usize,slice:usize){
    var from=begin
    while from<end {
        let count=slice.min(end-from)
        for p in ps {
            if p.once==0 { println("D {what} {p.name} {p.items} {from} {count} {csv(p.args)}") }
        }
        from+=count
    }
}
fn geometry(name:String,cs:List<usize>,once:List<usize>,each:List<usize>,ps:List<P>,output:usize,most:usize){
    println("P {name} {most}")
    var i=0usize
    println("B {i} SPOTS 8 {most*8}")
    i+=1
    for n in cs {
        let cap=if n!=0 {n} else {4usize}
        println("B {i} CONSTANT {n} {cap}")
        i+=1
    }
    for n in once { println("B {i} ONCE {n} {n.max(4)}"); i+=1 }
    let first=i
    for n in each { println("B {i} EACH {n} {(n*most).max(4)}"); i+=1 }
    println("B {i} SUMS 256 {most*SUMS*4}")
    for k in 0..cs.len() {if cs[k]!=0 {println("R {1+k}")}}
    for p in ps {
        if p.once!=0 {println("D once {p.name} {p.items} 0 {p.once} {csv(p.args)}")}
    }
    let n=3usize
    var spots=List<u8>()
    for v in [4294967293u32,5u32,75u32,4294967221u32,0u32,0u32] { put_u32(mut spots,v) }
    let rev=turned(spots,n,most)
    for slot in 0..most { println("T {slot} {u32_of(rev,8*slot)} {u32_of(rev,8*slot+4)}") }
    for wanted in [0usize,2usize,7usize]{
        println("S {wanted}")
        launches(String("reverse"),ps,most-n,most,wanted.max(1))
        println("D sums sums 64 {most-n} {n} {output},{i}")
        launches(String("forward"),ps,0,n,wanted.max(1))
    }
    // Original as_before and sums_of, with three position-dependent
    // synthetic rows on this actual output stride, then one altered word.
    let per=each[output-first]
    var raw:List<u8>=[0u8;20]
    var saved:List<u8>=[0u8;most*SUMS*4]
    for k in 0..n {
        for w in 0..per/4 {put_u32(mut raw,u32.wrap(w*31+k))}
        let col=sums_of(raw,20+k*per,per/4)
        for lane in 0..SUMS {
            for b in 0..4usize {saved[((most-1-k)*SUMS+lane)*4+b]=u8.wrap(col[lane]>>u32.wrap(b*8))}
        }
    }
    let same=as_before(raw,20,per,n,saved,most)
    raw[20+per+7]=raw[20+per+7]^128u8
    let altered=as_before(raw,20,per,n,saved,most)
    println("C {same} {altered}")
}
'''
for source,fun in [(plan,"pub fn put_u32("),(plan,"pub fn u32_of("),(helper,"fn turned("),
                   (helper,"fn as_before("),(helper,"fn sums_of(")]:
    program+='\n'+body(source,fun)+'\n'
program+='\npub fn main(){\n'+'\n'.join(statements)+'''
    for scene in 0..14usize {
        var head=List<u8>()
        assert(read_exact(mut head,36),"CPU receipt header")
        let n=usize(u32_of(head,32))
        let corner=usize(u32_of(head,8))
        var row=List<u8>()
        assert(read_exact(mut row,n*4),"CPU receipt row")
        for words in [corner,n] {
            let col=sums_of(row,0,words)
            var a=List<String>()
            for lane in col {a.push("{lane}")}
            println("L {scene} {words} {a.join(\",\")}")
        }
    }
}
'''
with tempfile.TemporaryDirectory(prefix="stock-host-layout-") as tmp:
    p=pathlib.Path(tmp); src=p/"stock_host_batch_projection.calx"; exe=p/"batch"
    src.write_text(program)
    subprocess.run([str(compiler.resolve()),"check","--jobs","1",str(src)],cwd=p,check=True,stdout=sys.stderr)
    subprocess.run([str(compiler.resolve()),"build","--jobs","1",str(src),"-o",str(exe)],cwd=p,check=True,stdout=sys.stderr)
    subprocess.run([str(exe)],input=inputs,check=True)
