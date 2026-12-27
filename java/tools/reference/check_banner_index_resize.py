#!/usr/bin/env python3
"""Native list-only banner table capacity/order witness, including cold read.

The pinned JavaHashMap runtime is compiled unmodified. The harness uses its
generated list put/take shape, threshold/early resize, stable native split and spare
node reuse. R repacks in current native iteration order and cold-reads into
a fresh default table, just as native MapData does.
"""
import hashlib
import pathlib
import subprocess
import sys
import tempfile
from check_frame_index_resize import ABI, REVISION, DIGEST

HARNESS = r"""
#include "calx_rt.h"
#include <assert.h>
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
typedef struct {cx_i32 hash,next; char key[64];} Node;
void cx_jt_treeify_bin(cx_jtable*,cx_usize,cx_jt_order,cx_i32);
void* cx_alloc(cx_usize n){return malloc(n);}
void* cx_realloc(void* p,cx_usize old,cx_usize n){(void)old;return realloc(p,n);}
void cx_free(void* p,cx_usize n){(void)n;free(p);}
static int order(const void* nodes,cx_i32 a,cx_i32 b){
    const Node* v=nodes;return strcmp(v[a].key,v[b].key);
}
static cx_u32 hash(const char* key){
    cx_u32 h=0;for(const char* k=key;*k;k++)h=h*31+(unsigned char)*k;
    return h^(h>>16);
}
static void put(cx_jtable* m,const char* key){
    if(!m->cap)cx_jt_resize(m,sizeof(Node),order);
    cx_u32 h=hash(key),b=h&(m->cap-1);cx_i32 tail=-1;int depth=0;
    for(cx_i32 i=cx_jt_first(m->heads[b]);i>=0;i=((Node*)m->nodes)[i].next){
        Node* nodes=m->nodes;depth++;
        assert(strcmp(nodes[i].key,key)!=0);tail=i;
    }
    // Native early 16/32-bin resize is admitted; a real tree is not.
    assert((depth<8||m->cap<64)&&m->len<256);
    cx_i32 i=cx_jt_new_node(m,sizeof(Node));
    Node* nodes=m->nodes;nodes[i]=(Node){(cx_i32)h,-1,""};strcpy(nodes[i].key,key);
    if(tail<0)m->heads[b]=i+1;else nodes[tail].next=i;
    if(depth>=8)cx_jt_treeify_bin(m,sizeof(Node),order,(cx_i32)h);
    if(++m->len>m->thr)cx_jt_resize(m,sizeof(Node),order);
    assert(!m->tree);
}
static void remove_key(cx_jtable* m,const char* key){
    cx_u32 h=hash(key),b=h&(m->cap-1);cx_i32 tail=-1,found=-1;
    for(cx_i32 i=cx_jt_first(m->heads[b]);i>=0;i=((Node*)m->nodes)[i].next){
        Node* nodes=m->nodes;
        if(nodes[i].hash==(cx_i32)h&&!strcmp(nodes[i].key,key)){found=i;break;}
        tail=i;
    }
    assert(found>=0);Node* nodes=m->nodes;
    if(tail<0)m->heads[b]=nodes[found].next+1;else nodes[tail].next=nodes[found].next;
    m->len--;nodes[found].next=(cx_i32)m->spare-1;m->spare=(cx_u32)found+1;
}
static void reload(cx_jtable* m){
    char keys[256][64];int n=0;Node* nodes=m->nodes;
    for(cx_u32 b=0;b<m->cap;b++){
        assert(m->heads[b]>=0);
        for(cx_i32 i=cx_jt_first(m->heads[b]);i>=0;i=nodes[i].next)strcpy(keys[n++],nodes[i].key);
    }
    cx_jt_free(m,sizeof(Node));memset(m,0,sizeof(*m));
    for(int i=0;i<n;i++)put(m,keys[i]);
}
int main(void){
    char op,at[64],key[64];cx_jtable m={0};
    for(int step=1;scanf(" %c %63s",&op,at)==2;step++){
        if(op=='R')reload(&m);
        else{
            int n=snprintf(key,sizeof key,"banner-%s",at);assert(n>0&&n<(int)sizeof(key));
            if(op=='+')put(&m,key);else{assert(op=='-');remove_key(&m,key);}
        }
        assert(m.cap<=512&&!m.tree);
        printf("step %d %c %s %u",step,op,at,m.cap);
        Node* nodes=m.nodes;
        for(cx_u32 b=0;b<m.cap;b++){
            assert(m.heads[b]>=0);
            for(cx_i32 i=cx_jt_first(m.heads[b]);i>=0;i=nodes[i].next)printf(" %s",nodes[i].key+7);
        }
        puts("");
    }
    cx_jt_free(&m,sizeof(Node));
}
"""

def main():
    if len(sys.argv) != 3:
        raise SystemExit("usage: check_banner_index_resize.py CALX_CHECKOUT JAVA_TABLE")
    source = subprocess.check_output(
        ["git", "-C", sys.argv[1], "show", f"{REVISION}:runtime/calx_jtable.c"])
    assert hashlib.sha256(source).hexdigest() == DIGEST
    java = pathlib.Path(sys.argv[2]).read_bytes()
    lines = java.splitlines()
    operations = b"\n".join(b" ".join(line.split()[2:4]) for line in lines) + b"\n"
    with tempfile.TemporaryDirectory() as name:
        d = pathlib.Path(name)
        (d / "calx_rt.h").write_text(ABI)
        (d / "calx_jtable.c").write_bytes(source)
        (d / "witness.c").write_text(HARNESS)
        subprocess.run(["cc", "-std=c11", "-O2", str(d / "calx_jtable.c"),
                        str(d / "witness.c"), "-o", str(d / "witness")], check=True)
        native = subprocess.check_output([str(d / "witness")], input=operations)
    if native != java:
        for j,n in zip(java.splitlines(),native.splitlines()):
            if j!=n:
                print("java",j[:1000].decode());print("native",n[:1000].decode());break
        raise AssertionError("native retained banner table differs")
    print(f"native retained table: {len(lines)} operations, {len(native)} bytes, sha256 {hashlib.sha256(native).hexdigest()}")

if __name__ == "__main__":
    main()
