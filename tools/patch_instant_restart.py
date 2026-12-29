#!/usr/bin/env python3
"""Instant-restart patch for SchoolBoyMod.dll (Schoolboy Speedrun Tool 3.0.0 -> 3.0.1).

Rewrites GameStateService.TryRestart so that, before invoking the game's
RestartGame(), it sets SessionManager.needWakeUp = true via the mod's own
ReflectionUtil helpers. After the RestartGame -> Loading -> Level_A reload,
GameManager.Start sees needWakeUp and plays the intro (wake-up) cutscene
immediately instead of showing the main menu and waiting for Continue.

The patch is applied directly to the compiled SchoolBoyMod.dll:
- two new #US strings ("SessionManager", "needWakeUp") appended by shifting
  the #GUID/#Blob/debug/import data 52 bytes within .text slack;
- new TryRestart body (with the original try/catch) placed in .text slack;
- version strings bumped 3.0.0 -> 3.0.1; Tick log line updated.

Run from repo root:  python3 tools/patch_instant_restart.py
Input : SBRA/BepInEx/plugins/SchoolBoyMod.dll  (must be the original 3.0.0 build)
Output: /tmp/work/SchoolBoyMod.patched.dll
"""
import struct, sys
sys.path.insert(0,'/tmp/work')

SRC="SBRA/BepInEx/plugins/SchoolBoyMod.dll"
DST="/tmp/work/SchoolBoyMod.patched.dll"
data=bytearray(open(SRC,'rb').read())
orig_len=len(data)

def u16(off): return struct.unpack_from('<H',data,off)[0]
def u32(off): return struct.unpack_from('<I',data,off)[0]
def p16(off,v): struct.pack_into('<H',data,off,v)
def p32(off,v): struct.pack_into('<I',data,off,v)

# ---------- layout constants (verified earlier) ----------
TEXT_RAW=0x200; TEXT_VA=0x2000; TEXT_VSIZE=0x1b92c; TEXT_RAWSIZE=0x1ba00
US_FILEOFF=0x134b8; US_SIZE=28732; US_END_FILEOFF=US_FILEOFF+US_SIZE  # 0x1a4f4
GUID_FILEOFF=0x1a4f4; BLOB_FILEOFF=0x1a504
DEBUG_RVA=0x1d7d4; IMPORT_RVA=0x1d8d4
def rva2off_text(rva): return rva-TEXT_VA+TEXT_RAW
assert rva2off_text(DEBUG_RVA)==0x1b9d4
assert rva2off_text(IMPORT_RVA)==0x1bad4
assert all(b==0 for b in data[TEXT_RAW+TEXT_VSIZE:TEXT_RAW+TEXT_RAWSIZE]), "slack not zero"

K=52  # US heap growth: "SessionManager"(30) + "needWakeUp"(22)

# ---------- 1) version bump 3.0.0 -> 3.0.1 everywhere (same length) ----------
n_ascii=0; i=0
while True:
    i=data.find(b"3.0.0", i)
    if i<0: break
    assert data[i+4:i+5]==b'0'
    data[i+4]=ord('1'); n_ascii+=1; i+=5
n_utf16=0; i=0
while True:
    i=data.find("3.0.0".encode('utf-16-le'), i)
    if i<0: break
    assert data[i+8]==0x30 and data[i+9]==0x00
    data[i+8]=0x31; n_utf16+=1; i+=10
print(f"version bump: ascii={n_ascii} utf16={n_utf16}")
assert n_ascii==3 and n_utf16==6

# ---------- 2) Tick log string rewrite (shorter, in place) ----------
old_log="Restart hotkey: invoked the game's RestartGame method."
new_log="Restart hotkey: instant restart invoked."
assert len(new_log)<=len(old_log)
US_OFF_LOG=0x6fbf
foff_log=US_FILEOFF+US_OFF_LOG
old_entry_len=1+(2*len(old_log)+1)
assert data[foff_log]==2*len(old_log)+1
assert data[foff_log+1:foff_log+1+2*len(old_log)].decode('utf-16-le')==old_log
new_entry=bytes([2*len(new_log)+1])+new_log.encode('utf-16-le')+b'\x00'
assert len(new_entry)<=old_entry_len
data[foff_log:foff_log+old_entry_len]=new_entry + b'\x00'*(old_entry_len-len(new_entry))
print("log string rewritten:", repr(new_log))

# ---------- 3) shift GUID/Blob/debug/import region inside .text by K ----------
shift_src=US_END_FILEOFF
shift_end=TEXT_RAW+TEXT_VSIZE
chunk=bytes(data[shift_src:shift_end])
assert len(chunk)==0x1638, hex(len(chunk))
data[shift_src+K:shift_src+K+len(chunk)]=chunk

# ---------- 4) append new US strings at old US heap end ----------
def us_entry(s):
    b=s.encode('utf-16-le')
    follow=len(b)+1
    assert follow<128
    return bytes([follow])+b+b'\x00'
e1=us_entry("SessionManager"); e2=us_entry("needWakeUp")
assert len(e1)==30 and len(e2)==22
data[shift_src:shift_src+30]=e1
data[shift_src+30:shift_src+52]=e2
TOK_SESSION=0x70000000|(US_SIZE)
TOK_WAKEUP=0x70000000|(US_SIZE+30)
print(f"new US tokens: SessionManager={TOK_SESSION:#x} needWakeUp={TOK_WAKEUP:#x}")

# ---------- 5) metadata stream headers ----------
META_RVA=0xd590; META_FILEOFF=rva2off_text(META_RVA)
# parse root: 'BSJB', maj,min,reserved, verLen(u32), version, flags u16, streams u16, then headers
assert data[META_FILEOFF:META_FILEOFF+4]==b'BSJB'
ver_len=u32(META_FILEOFF+12)
p=META_FILEOFF+16+ver_len
if (p-META_FILEOFF)%4: p+=4-((p-META_FILEOFF)%4)
nstreams=u16(p+2); p+=4
print("metadata streams:",nstreams)
for _ in range(nstreams):
    soff=u32(p); ssize=u32(p+4)
    name_start=p+8
    name_end=data.index(b'\x00',name_start)
    name=bytes(data[name_start:name_end]).decode()
    print(f"  stream {name}: off={soff:#x} size={ssize:#x} hdrfileoff={p:#x}")
    if name=='#US':
        assert ssize==US_SIZE
        p32(p+4, ssize+K)
    elif name=='#GUID':
        p32(p+0, soff+K)
    elif name=='#Blob':
        p32(p+0, soff+K)
    p=name_end+1
    while (p-META_FILEOFF)%4: p+=1

# ---------- 6) CLI header MetaDataSize ----------
CLI_FILEOFF=rva2off_text(0x2008)
mdsize=u32(CLI_FILEOFF+12)
print("CLI MetaDataSize before",hex(mdsize))
p32(CLI_FILEOFF+12, mdsize+K)

# ---------- 7) optional header data directories (IMPORT idx1, DEBUG idx6) ----------
e_lfanew=u32(0x3c)
opt_off=e_lfanew+4+20
dd_off=opt_off+96
assert u32(dd_off+1*8)==IMPORT_RVA and u32(dd_off+6*8)==DEBUG_RVA, (hex(u32(dd_off+8)),hex(u32(dd_off+48)))
p32(dd_off+1*8, IMPORT_RVA+K)
p32(dd_off+6*8, DEBUG_RVA+K)

# ---------- 8) debug entries (shifted location) ----------
dbg_fileoff=rva2off_text(DEBUG_RVA)+K
for ei in range(2):
    eo=dbg_fileoff+ei*28
    addr=u32(eo+24); ptr=u32(eo+28-4)  # AddrRVA at +24, PtrToRaw at +28? struct IMAGE_DEBUG_DIRECTORY: Characteristics0,TimeStamp4,MajVer8,MinVer10,Type12,SizeOfData16,AddressOfRawData20,PointerToRawData24
    # correct offsets: AddressOfRawData=+20, PointerToRawData=+24 (total 28)
    addr=u32(eo+20); ptr=u32(eo+24)
    print(f"debug entry{ei}: AddrRVA={addr:#x} Ptr={ptr:#x} Size={u32(eo+16)} Type={u32(eo+12)}")
    p32(eo+20, addr+K); p32(eo+24, ptr+K)

# ---------- 9) import descriptor0 (shifted) ----------
imp_fileoff=rva2off_text(IMPORT_RVA)+K
ilt=u32(imp_fileoff); nm=u32(imp_fileoff+12); iat=u32(imp_fileoff+16)
print(f"import desc0: ILT={ilt:#x} Name={nm:#x} IAT={iat:#x}")
assert ilt==0x1d8fc and nm==0x1d916 and iat==0x2000
p32(imp_fileoff+0, ilt+K)
p32(imp_fileoff+12, nm+K)

# ---------- 10) assemble new TryRestart body ----------
# tokens
T_GET_CANRESTART=0x06000043
T_TYPE=0x0600016e
T_FINDOBJECT=0x06000173
T_SET=0x06000172
T_ACCESSTOOLS_METHOD=0x0a000084
T_OP_EQUALITY=0x0a000085
T_INVOKE=0x0a000086
T_GET_LOG=0x060000f0
T_EX_MSG=0x0a00002e
T_CONCAT=0x0a00002f
T_LOGERROR=0x0a000087
F_MANAGER=0x04000025
F_MGRTYPE=0x04000024
T_BOOLEAN=0x01000066
TOK_RESTART=0x70000905
TOK_FAILED=0x7000091d

code=bytearray()
labels={}
fixups=[]  # (pos, kind, label) kind: 's' short branch disp8 at pos, 'leave' same
def emit(*bs):
    for b in bs: code.append(b & 0xff)
def emit_tok(tok): code.extend(struct.pack('<I',tok))
def here(): return len(code)
def label(name): labels[name]=len(code)

emit(0x02)                    # 0000 ldarg.0
emit(0x28); emit_tok(T_GET_CANRESTART)  # 0001 call
pos_br=here(); emit(0x2d,0)   # 0006 brtrue.s Ltry
emit(0x16,0x2a)               # 0008 ldc.i4.0 ; 0009 ret
label('Ltry'); emit(0x00)     # 000a nop
emit(0x72); emit_tok(TOK_SESSION)    # 000b ldstr SessionManager
emit(0x28); emit_tok(T_TYPE)         # 0010 call ReflectionUtil.Type
emit(0x28); emit_tok(T_FINDOBJECT)   # 0015 call FindObject
emit(0x72); emit_tok(TOK_WAKEUP)     # 001a ldstr needWakeUp
emit(0x17)                    # 001f ldc.i4.1
emit(0x8c); emit_tok(T_BOOLEAN)      # 0020 box Boolean
emit(0x28); emit_tok(T_SET)          # 0025 call ReflectionUtil.Set
emit(0x26)                    # 002a pop
emit(0x02)                    # 002b ldarg.0
emit(0x7b); emit_tok(F_MGRTYPE)      # 002c ldfld _managerType
emit(0x72); emit_tok(TOK_RESTART)    # 0031 ldstr RestartGame
emit(0x14,0x14)               # 0036 ldnull x2
emit(0x28); emit_tok(T_ACCESSTOOLS_METHOD)  # 0038 call AccessTools.Method
emit(0x0a)                    # 003d stloc.0
emit(0x06)                    # 003e ldloc.0
emit(0x14)                    # 003f ldnull
emit(0x28); emit_tok(T_OP_EQUALITY)  # 0040 call op_Equality
pos_bf=here(); emit(0x2c,0)   # 0045 brfalse.s Linvoke
emit(0x16,0x0b)               # 0047 ldc.i4.0 ; 0048 stloc.1
pos_lv1=here(); emit(0xde,0)  # 0049 leave.s Lend
label('Linvoke')
emit(0x06)                    # 004b ldloc.0
emit(0x02)                    # 004c ldarg.0
emit(0x7b); emit_tok(F_MANAGER)      # 004d ldfld _manager
emit(0x14)                    # 0052 ldnull
emit(0x6f); emit_tok(T_INVOKE)       # 0053 callvirt Invoke
emit(0x26)                    # 0058 pop
emit(0x17,0x0b)               # 0059 ldc.i4.1 ; 005a stloc.1
pos_lv2=here(); emit(0xde,0)  # 005b leave.s Lend
label('Lhandler')
emit(0x0c)                    # 005d stloc.2
emit(0x28); emit_tok(T_GET_LOG)      # 005e call get_Log
emit(0x72); emit_tok(TOK_FAILED)     # 0063 ldstr failed
emit(0x08)                    # 0068 ldloc.2
emit(0x6f); emit_tok(T_EX_MSG)       # 0069 callvirt get_Message
emit(0x28); emit_tok(T_CONCAT)       # 006e call Concat
emit(0x6f); emit_tok(T_LOGERROR)     # 0073 callvirt LogError
emit(0x16,0x0b)               # 0078 ldc.i4.0 ; 0079 stloc.1
pos_lv3=here(); emit(0xde,0)  # 007a leave.s Lend
label('Lend')
emit(0x07,0x2a)               # 007c ldloc.1 ; 007d ret

def fix(pos, lab):
    disp=labels[lab]-(pos+2)
    assert -128<=disp<=127, (lab,disp)
    code[pos+1]=disp & 0xff
# pos_br is opcode pos; operand at pos+1; target end = pos+2
for pos,lab in [(pos_br,'Ltry'),(pos_bf,'Linvoke'),(pos_lv1,'Lend'),(pos_lv2,'Lend'),(pos_lv3,'Lend')]:
    fix(pos,lab)
print("labels:",{k:hex(v) for k,v in labels.items()})
print("code size:",len(code), hex(len(code)))
assert labels['Ltry']==0x0a and labels['Linvoke']==0x4b and labels['Lhandler']==0x5d and labels['Lend']==0x7c
assert len(code)==0x7e

try_off=0x0b; try_len=labels['Lhandler']-try_off
hdl_off=labels['Lhandler']; hdl_len=labels['Lend']-hdl_off
print(f"EH try off={try_off} len={try_len} handler off={hdl_off} len={hdl_len}")
assert try_len<256 and hdl_len<256

fat_hdr=struct.pack('<HHII', 0x301b, 8, len(code), 0x11000013)
eh_sect=bytes([0x01,0x10,0x00,0x00])+struct.pack('<HHBHB', 0, try_off, try_len, hdl_off, hdl_len)+struct.pack('<I',0x01000016)
body=fat_hdr+bytes(code)
body+=b'\x00'*((4-(len(body)%4))%4)
body+=eh_sect
print("body total:",len(body), hex(len(body)))
assert len(body)<=160

# ---------- 11) write cave in .text slack (after shifted VSize) ----------
CAVE_RVA=TEXT_VA+TEXT_VSIZE+K
CAVE_FILEOFF=TEXT_RAW+TEXT_VSIZE+K
print(f"cave RVA={CAVE_RVA:#x} fileoff={CAVE_FILEOFF:#x}")
assert all(b==0 for b in data[CAVE_FILEOFF:CAVE_FILEOFF+len(body)])
data[CAVE_FILEOFF:CAVE_FILEOFF+len(body)]=body

# ---------- 12) .text VirtualSize += K + body ----------
sec_hdr_off=0x178  # from earlier probe: section headers start 0x178; first header .text
# verify by name
assert data[sec_hdr_off:sec_hdr_off+5]==b'.text', data[sec_hdr_off:sec_hdr_off+8]
old_vsize=u32(sec_hdr_off+8)
assert old_vsize==TEXT_VSIZE
p32(sec_hdr_off+8, old_vsize+K+len(body))
print(f".text VSize {old_vsize:#x} -> {old_vsize+K+len(body):#x} (RawSize {TEXT_RAWSIZE:#x})")
assert old_vsize+K+len(body)<=TEXT_RAWSIZE

# ---------- 13) TryRestart MethodDef RVA -> cave ----------
from ildis import Resolver
r=Resolver(SRC)
row_idx=None
for rid,row in enumerate(r.t.MethodDef.rows,1):
    if str(row.Name)=='TryRestart' and r.method_owner.get(rid,("",None))[0].endswith('GameStateService'):
        row_idx=rid; trow=row; break
print("TryRestart rid",row_idx,"old RVA",hex(trow.Rva))
assert trow.Rva==0x34d0
# dnfile row struct file offset for Rva field:
try:
    foff=trow.struct.get_field_absolute_offset('Rva')
except Exception as ex:
    print("get_field_absolute_offset failed",ex); raise
print("Rva field fileoff",hex(foff), "current value",hex(u32(foff)))
assert u32(foff)==0x34d0
p32(foff, CAVE_RVA)


# ---------- 13) fix IAT[0] / ILT[0] import-name RVAs (shifted region) ----------
# IMAGE_IMPORT_BY_NAME ("_CorDllMain") moved from RVA 0x1d908 to 0x1d93c.
# IAT[0] is at fileoff 0x200 (RVA 0x2000); ILT[0] is at the shifted ILT array.
for off in (0x200, rva2off_text(0x1d8fc)+K):
    assert u32(off)==0x1d908, (hex(off), hex(u32(off)))
    p32(off, 0x1d908+K)
print("IAT[0]/ILT[0] ->", hex(0x1d908+K))

assert len(data)==orig_len
open(DST,'wb').write(data)
print("written",DST,len(data))
