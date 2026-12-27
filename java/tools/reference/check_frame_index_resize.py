#!/usr/bin/env python3
"""Compare Java's saved-frame index with the pinned native JavaHashMap runtime.

Input: a local checkout of ellipog/calx and stdout from
StockTrackingMultipleFixedFramesTest --resize-table. No compiler/LLVM build.
The exact runtime C file is compiled unmodified; the harness drives its
list-only append/resize operations and replaces its allocator with libc.
"""
import hashlib
import pathlib
import subprocess
import sys
import tempfile

REVISION = "d41d6e119a66983359184bdde464281da7c4debb"
DIGEST = "4e99743f76b12dcd77335f05f01c26e3f163f177005667b5edfb5c8f72e36db9"
# Only the pinned runtime's JavaHashMap ABI is needed. The complete runtime
# header includes Clang-only SIMD types unrelated to hash-table traversal.
ABI = r"""
#include <stddef.h>
#include <stdint.h>
typedef int32_t cx_i32; typedef uint8_t cx_u8; typedef uint32_t cx_u32;
typedef uint64_t cx_u64; typedef size_t cx_usize; typedef _Bool cx_bool;
typedef struct { const cx_u8* ptr; cx_usize len; } cx_str;
typedef struct { cx_i32 prev,parent,left,right; cx_bool red; } cx_jtnode;
typedef struct {
  cx_i32* heads; void* nodes; cx_jtnode* tree; cx_i32* order;
  cx_u32 len,cap,thr,used,room,spare;
} cx_jtable;
typedef int (*cx_jt_order)(const void*,cx_i32,cx_i32);
#define CX_JT_HASH(nodes,size,i) (((cx_i32*)((char*)(nodes)+(cx_usize)(i)*(size)))[0])
#define CX_JT_NEXT(nodes,size,i) (((cx_i32*)((char*)(nodes)+(cx_usize)(i)*(size)))[1])
static inline cx_i32 cx_jt_first(cx_i32 head){return (head<0?-head:head)-1;}
void* cx_alloc(cx_usize size);
void* cx_realloc(void* p,cx_usize old,cx_usize size);
void cx_free(void* p,cx_usize size);
void cx_jt_resize(cx_jtable*,cx_usize,cx_jt_order);
cx_i32 cx_jt_new_node(cx_jtable*,cx_usize);
void cx_jt_free(cx_jtable*,cx_usize);
void cx_jt_forget_order(cx_jtable*);
"""
HARNESS = r"""
#include "calx_rt.h"
#include <assert.h>
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
typedef struct {cx_i32 hash,next; char key[64];} Node;
void* cx_alloc(cx_usize n){return malloc(n);}
void* cx_realloc(void* p,cx_usize old,cx_usize n){(void)old; return realloc(p,n);}
void cx_free(void* p,cx_usize n){(void)n;free(p);}
static int order(const void* nodes,cx_i32 a,cx_i32 b){
    const Node* v=nodes;return strcmp(v[a].key,v[b].key);
}
int main(void){
    char at[64],key[64];cx_jtable m={0};
    for(int step=1;scanf("%63s",at)==1;step++){
        int n=snprintf(key,sizeof key,"frame-%s",at);
        assert(n>0&&n<(int)sizeof(key));cx_u32 h=0;
        for(const char* k=key;*k;k++)h=h*31+(unsigned char)*k;
        h^=h>>16;
        if(!m.cap)cx_jt_resize(&m,sizeof(Node),order);
        cx_u32 b=h&(m.cap-1);cx_i32 a=cx_jt_first(m.heads[b]),tail=-1;int depth=0;
        while(a>=0){
            const Node* nodes=m.nodes;
            assert(strcmp(nodes[a].key,key)!=0);depth++;
            tail=a;a=nodes[a].next;
        }
        assert(depth<8); // certificate: native treeify cannot be reached
        cx_i32 i=cx_jt_new_node(&m,sizeof(Node));
        Node* nodes=m.nodes;nodes[i]=(Node){(cx_i32)h,-1,""};
        strcpy(nodes[i].key,key);
        if(tail<0)m.heads[b]=i+1;else nodes[tail].next=i;
        if(++m.len>m.thr)cx_jt_resize(&m,sizeof(Node),order);
        printf("step %d %s",step,at);
        nodes=m.nodes;
        for(cx_u32 bucket=0;bucket<m.cap;bucket++){
            assert(m.heads[bucket]>=0);
            for(cx_i32 k=cx_jt_first(m.heads[bucket]);k>=0;k=nodes[k].next)
                printf(" %s",nodes[k].key+6);
        }
        puts("");
    }
    assert(m.len==256 && m.cap==512 && !m.tree);
    cx_jt_free(&m,sizeof(Node));
}
"""


def main():
    if len(sys.argv) != 3:
        raise SystemExit("usage: check_frame_index_resize.py CALX_CHECKOUT JAVA_TABLE")
    source = subprocess.check_output(
        ["git", "-C", sys.argv[1], "show", f"{REVISION}:runtime/calx_jtable.c"]
    )
    assert hashlib.sha256(source).hexdigest() == DIGEST, "unexpected native runtime"
    java = pathlib.Path(sys.argv[2]).read_bytes()
    lines = java.splitlines()
    assert len(lines) == 256
    anchors = b"\n".join(line.split()[2] for line in lines) + b"\n"
    with tempfile.TemporaryDirectory() as dir_name:
        d = pathlib.Path(dir_name)
        (d / "calx_rt.h").write_text(ABI)
        (d / "calx_jtable.c").write_bytes(source)
        (d / "witness.c").write_text(HARNESS)
        subprocess.run(
            ["cc", "-std=c11", "-O2", str(d / "calx_jtable.c"),
             str(d / "witness.c"), "-o", str(d / "witness")], check=True,
        )
        native = subprocess.check_output([str(d / "witness")], input=anchors)
    assert native == java, "native saved index order differs"
    print(f"native table: {len(lines)} inserts, {len(native)} bytes, sha256 {hashlib.sha256(native).hexdigest()}")


if __name__ == "__main__":
    main()
