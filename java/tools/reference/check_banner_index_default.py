#!/usr/bin/env python3
"""Compare the bounded mutable banner index with pinned native default bins.

The native runtime is compiled unchanged. The harness reproduces the
list-only generated put/take/free-slot fragments in compiler/src/emit.cpp;
it asserts that neither a size resize nor treeify is reached.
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
void* cx_alloc(cx_usize n){return malloc(n);}
void* cx_realloc(void* p,cx_usize old,cx_usize n){(void)old;return realloc(p,n);}
void cx_free(void* p,cx_usize n){(void)n;free(p);}
static int order(const void* nodes,cx_i32 a,cx_i32 b){
    const Node* v=nodes;return strcmp(v[a].key,v[b].key);
}
int main(void){
    char op,at[64],key[64];cx_jtable m={0};
    for(int step=1;scanf(" %c %63s",&op,at)==2;step++){
        assert(op=='+'||op=='-');
        int n=snprintf(key,sizeof key,"banner-%s",at);
        assert(n>0&&n<(int)sizeof(key));cx_u32 h=0;
        for(const char* k=key;*k;k++)h=h*31+(unsigned char)*k;
        h^=h>>16;
        if(!m.cap){assert(op=='+');cx_jt_resize(&m,sizeof(Node),order);}
        assert(m.cap==16&&!m.tree);
        cx_u32 b=h&(m.cap-1);cx_i32 found=-1,tail=-1;
        int depth=0;
        for(cx_i32 i=cx_jt_first(m.heads[b]);i>=0;i=((Node*)m.nodes)[i].next){
            Node* nodes=m.nodes;depth++;
            if(nodes[i].hash==(cx_i32)h&&!strcmp(nodes[i].key,key)){found=i;break;}
            tail=i;
        }
        if(op=='+'){
            assert(found<0&&depth<8&&m.len<12);
            cx_i32 i=cx_jt_new_node(&m,sizeof(Node));
            Node* nodes=m.nodes;nodes[i]=(Node){(cx_i32)h,-1,""};strcpy(nodes[i].key,key);
            if(tail<0)m.heads[b]=i+1;else nodes[tail].next=i;
            assert(++m.len<=m.thr);
        }else{
            assert(found>=0);
            Node* nodes=m.nodes;
            if(tail<0)m.heads[b]=nodes[found].next+1;else nodes[tail].next=nodes[found].next;
            m.len--;
            // The generated map remove releases its node to the
            // same spare chain consumed by cx_jt_new_node.
            nodes[found].next=(cx_i32)m.spare-1;m.spare=(cx_u32)found+1;
        }
        printf("step %d %c %s",step,op,at);
        Node* nodes=m.nodes;
        for(cx_u32 bucket=0;bucket<m.cap;bucket++){
            assert(m.heads[bucket]>=0);
            for(cx_i32 i=cx_jt_first(m.heads[bucket]);i>=0;i=nodes[i].next)
                printf(" %s",nodes[i].key+7);
        }
        puts("");
    }
    assert(m.cap==16&&!m.tree);
    cx_jt_free(&m,sizeof(Node));
}
"""


def main():
    if len(sys.argv) != 3:
        raise SystemExit("usage: check_banner_index_default.py CALX_CHECKOUT JAVA_TABLE")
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
    assert native == java, "native banner index order differs"
    print(f"native default table: {len(lines)} mutations, {len(native)} bytes, sha256 {hashlib.sha256(native).hexdigest()}")


if __name__ == "__main__":
    main()
