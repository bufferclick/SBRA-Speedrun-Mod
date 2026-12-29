#!/usr/bin/env python3
"""Instant-restart patch for SchoolBoyMod.dll (3.0.0 -> 3.0.2).

Supersedes the 3.0.1 approach (Loading scene + needWakeUp dream animation),
which playtested badly: long loading bar + wake-up cutscene.

Pressing the restart hotkey now:
 1. resets Time.timeScale to 1,
 2. sets SessionManager.currentRestartLevel = "InstantRestart" (marker),
 3. synchronously loads "Level_A" via SceneManager.LoadScene (no Loading
    scene / long loading bar),
and GameStateService.Tick (mod code, appended block) then detects the marker
on the fresh scene, clears it, and invokes GameManager.PressToStart() -- the
same call the menu Continue button makes -- so the normal default intro
cutscene plays (skippable by pressing twice at the bottom), exactly like a
fresh game start. No needWakeUp / dream wake-up timeline.

Applied by direct byte/IL patching of the compiled 3.0.0 DLL:
- version strings 3.0.0 -> 3.0.2 in place;
- Tick log string rewritten in place (shorter);
- .text raw section extended by 0x400 bytes (inserted before .rsrc);
  section raw pointers of .rsrc/.reloc shifted accordingly;
- nine new #US strings appended (K bytes), #GUID/#Blob/debug/import data
  shifted by K inside .text;
- GameStateService.TryRestart replaced with a new body (in extended region);
- GameStateService.Tick relocated: original code + appended marker-check
  block (final ret -> br.s into the block);
- MethodDef RVAs for TryRestart (rid 71) and Tick (rid 68) repointed.

Run from repo root:  python3 tools/patch_instant_restart.py [input.dll] [output.dll]
Input : pristine 3.0.0 DLL. Default: extracted from git commit 43cbded
        (the repo DLL itself is already patched, so it cannot be the input).
Output: /tmp/work/SchoolBoyMod.patched.dll
Requires /tmp/work/ildis.py (dnfile-based IL disassembler) on sys.path.
"""
import struct, sys, subprocess
sys.path.insert(0, '/tmp/work')
from ildis import Resolver

if len(sys.argv) > 1:
    SRC = sys.argv[1]
else:
    SRC = "/tmp/work/SchoolBoyMod.orig.dll"
    blob = subprocess.check_output(
        ['git', 'show', '43cbdedec21074e673b70b570ce40b7f82840a0f:SBRA/BepInEx/plugins/SchoolBoyMod.dll'])
    open(SRC, 'wb').write(blob)
DST = sys.argv[2] if len(sys.argv) > 2 else "/tmp/work/SchoolBoyMod.patched.dll"
data = bytearray(open(SRC, 'rb').read())
orig_len = len(data)

def u16(o): return struct.unpack_from('<H', data, o)[0]
def u32(o): return struct.unpack_from('<I', data, o)[0]
def p16(o, v): struct.pack_into('<H', data, o, v)
def p32(o, v): struct.pack_into('<I', data, o, v)

# ---------- layout constants (original 3.0.0 DLL, verified) ----------
TEXT_RAW = 0x200; TEXT_VA = 0x2000; TEXT_VSIZE = 0x1b92c; TEXT_RAWSIZE = 0x1ba00
US_FILEOFF = 0x134b8; US_SIZE = 28732; US_END = US_FILEOFF + US_SIZE   # 0x1a4f4
DEBUG_RVA = 0x1d7d4; IMPORT_RVA = 0x1d8d4
SEC_HDR = 0x178
def r2o(rva): return rva - TEXT_VA + TEXT_RAW
assert data[SEC_HDR:SEC_HDR+5] == b'.text'
assert data[SEC_HDR+40:SEC_HDR+45] == b'.rsrc'
assert data[SEC_HDR+80:SEC_HDR+86] == b'.reloc'
assert u32(SEC_HDR+8) == TEXT_VSIZE and u32(SEC_HDR+16) == TEXT_RAWSIZE
assert u32(SEC_HDR+40+20) == 0x1bc00 and u32(SEC_HDR+80+20) == 0x1c000
assert all(b == 0 for b in data[TEXT_RAW+TEXT_VSIZE:0x1bc00]), "text slack not zero"
assert r2o(DEBUG_RVA) == 0x1b9d4 and r2o(IMPORT_RVA) == 0x1bad4

# ---------- token self-verification on the ORIGINAL dll ----------
r0 = Resolver(SRC)
def mref(tok):
    row = r0.t.MemberRef.rows[(tok & 0xffffff) - 1]
    return r0.coded_typeref(getattr(row, 'Class', None)) + '::' + str(row.Name)
def tref(tok):
    row = r0.t.TypeRef.rows[(tok & 0xffffff) - 1]
    return str(row.TypeNamespace) + '.' + str(row.TypeName)
def mdef_name(tok, owner_sub):
    rid = tok & 0xffffff
    assert r0.method_owner[rid][0].endswith(owner_sub), (tok, r0.method_owner[rid])
    return str(r0.t.MethodDef.rows[rid-1].Name)
assert mref(0xa000081) == 'HarmonyLib.AccessTools::Property'
assert mref(0xa000084) == 'HarmonyLib.AccessTools::Method'
assert mref(0xa000090) == 'System.Reflection.PropertyInfo::SetValue'
assert mref(0xa000086) == 'System.Reflection.MethodBase::Invoke'
assert mref(0xa0000a3) == 'System.Type::GetTypeFromHandle'
assert mref(0xa000068) == 'System.String::op_Equality'
assert mref(0xa00002f) == 'System.String::Concat'
assert mref(0xa00002e) == 'System.Exception::get_Message'
assert mref(0xa000087) == 'BepInEx.Logging.ManualLogSource::LogError'
assert tref(0x01000022) == 'System.Type'
assert tref(0x01000012) == 'System.Object'
assert tref(0x0100004a) == 'System.String'
assert tref(0x0100006d) == 'System.Single'
assert mdef_name(0x0600016e, 'ReflectionUtil') == 'Type'
assert mdef_name(0x06000170, 'ReflectionUtil') == 'Get'
assert mdef_name(0x06000172, 'ReflectionUtil') == 'Set'
assert mdef_name(0x06000173, 'ReflectionUtil') == 'FindObject'
assert mdef_name(0x060000f0, 'Plugin') == 'get_Log'
assert mdef_name(0x06000043, 'GameStateService') == 'get_CanRestart'
# IsAlive (GameStateService static helper)
isalive = [rid for rid, row in enumerate(r0.t.MethodDef.rows, 1)
           if str(row.Name) == 'IsAlive' and r0.method_owner[rid][0].endswith('GameStateService')]
assert len(isalive) == 1, isalive
T_ISALIVE = 0x06000000 | isalive[0]
print("IsAlive token:", hex(T_ISALIVE))
# field tokens
def fname(tok, owner_sub):
    rid = tok & 0xffffff
    row = r0.t.Field.rows[rid-1]
    return str(row.Name)
assert fname(0x04000024, 'GameStateService') == '_managerType'
assert fname(0x04000025, 'GameStateService') == '_manager'
print("token verification OK")

# ---------- tokens used by new code ----------
T_CANRESTART = 0x06000043
T_TYPE = 0x0600016e; T_GET = 0x06000170; T_SET = 0x06000172; T_FINDOBJ = 0x06000173
T_ACC_METHOD = 0x0a000084; T_ACC_PROP = 0x0a000081
T_PI_SETVALUE = 0x0a000090; T_INVOKE = 0x0a000086; T_GETTYPEFROMHANDLE = 0x0a0000a3
T_STR_EQ = 0x0a000068; T_CONCAT = 0x0a00002f; T_EX_MSG = 0x0a00002e; T_LOGERROR = 0x0a000087
T_GET_LOG = 0x060000f0
F_MGRTYPE = 0x04000024; F_MANAGER = 0x04000025
TY_TYPE = 0x01000022; TY_OBJECT = 0x01000012; TY_STRING = 0x0100004a; TY_SINGLE = 0x0100006d
TOK_FAILED = 0x7000091d
TOK_EMPTY = 0x70000000

class Asm:
    def __init__(self): self.code = bytearray(); self.labels = {}; self.fix = []
    def e(self, *bs):
        for b in bs: self.code.append(b & 0xff)
    def tok(self, t): self.code.extend(struct.pack('<I', t))
    def lab(self, n): self.labels[n] = len(self.code)
    def br(self, op, name):
        self.code.append(op); self.code.append(0); self.fix.append((len(self.code)-1, name))
    def __len__(self): return len(self.code)
    def done(self):
        for pos, name in self.fix:
            d = self.labels[name] - (pos + 1)
            assert -128 <= d <= 127, (name, d)
            self.code[pos] = d & 0xff
        return bytes(self.code)

# ---------- 1) version bump 3.0.0 -> 3.0.2 ----------
n = 0; i = 0
while True:
    i = data.find(b"3.0.0", i)
    if i < 0: break
    data[i+4] = ord('2'); n += 1; i += 5
assert n == 3, n
n = 0; i = 0
while True:
    i = data.find("3.0.0".encode('utf-16-le'), i)
    if i < 0: break
    data[i+8] = 0x32; n += 1; i += 10
assert n == 6, n
print("version bumped to 3.0.2 (ascii=3 utf16=6)")

# ---------- 2) RestartFeature log string rewrite ----------
old_log = "Restart hotkey: invoked the game's RestartGame method."
new_log = "Restart hotkey: instant restart invoked."
foff = US_FILEOFF + 0x6fbf
assert data[foff] == 2*len(old_log) + 1
entry = bytes([2*len(new_log)+1]) + new_log.encode('utf-16-le') + b'\x00'
oldlen = 1 + 2*len(old_log) + 1
data[foff:foff+oldlen] = entry + b'\x00' * (oldlen - len(entry))

# capture original Tick code (for relocation) before any structural change
tick_row = r0.t.MethodDef.rows[67]  # rid 68
assert str(tick_row.Name) == 'Tick' and tick_row.Rva == 0x3328
tick_off = r2o(0x3328)
tflags, tms = struct.unpack_from('<HH', data, tick_off)
tcs, tltok = struct.unpack_from('<II', data, tick_off+4)
assert tflags == 0x3013 and tms == 3 and tcs == 378 and tltok == 0x11000012, (hex(tflags), tms, tcs, hex(tltok))
tick_code_orig = bytes(data[tick_off+12:tick_off+12+378])
assert tick_code_orig[-1] == 0x2a, "Tick last byte must be ret"
tr_row = r0.t.MethodDef.rows[70]   # rid 71
assert str(tr_row.Name) == 'TryRestart' and tr_row.Rva == 0x34d0

# ---------- 3) extend .text raw by EXT (insert before .rsrc) ----------
EXT = 0x400; INS = 0x1bc00
chunk = bytes(data[US_END:TEXT_RAW+TEXT_VSIZE])   # shifted region (GUID/Blob/debug/import)
assert len(chunk) == 0x1638, hex(len(chunk))
data[INS:INS] = b'\x00' * EXT
assert len(data) == orig_len + EXT
p32(SEC_HDR+16, TEXT_RAWSIZE + EXT)          # .text SizeOfRawData
p32(SEC_HDR+8,  TEXT_VSIZE + EXT)            # .text VirtualSize
p32(SEC_HDR+40+20, 0x1bc00 + EXT)            # .rsrc PointerToRawData
p32(SEC_HDR+80+20, 0x1c000 + EXT)            # .reloc PointerToRawData

# ---------- 4) append US strings, shift region by K ----------
def us_entry(s):
    b = s.encode('utf-16-le'); f = len(b) + 1; assert f < 128
    return bytes([f]) + b + b'\x00'
NEW_STRINGS = ["SessionManager", "currentRestartLevel", "InstantRestart", "PressToStart",
               "Level_A", "LoadScene", "UnityEngine.SceneManagement.SceneManager",
               "UnityEngine.Time", "timeScale"]
entries = [us_entry(s) for s in NEW_STRINGS]
K = sum(len(e) for e in entries)
print("US growth K =", K)
TOK = {}; off = US_SIZE
for s, e in zip(NEW_STRINGS, entries):
    TOK[s] = 0x70000000 | off; off += len(e)
data[US_END+K:US_END+K+len(chunk)] = chunk
pos = US_END
for e in entries:
    data[pos:pos+len(e)] = e; pos += len(e)

# ---------- 5) metadata stream headers ----------
META_FILEOFF = r2o(0xd590)
assert data[META_FILEOFF:META_FILEOFF+4] == b'BSJB'
ver_len = u32(META_FILEOFF+12); p = META_FILEOFF + 16 + ver_len
while (p - META_FILEOFF) % 4: p += 1
nstreams = u16(p+2); p += 4
for _ in range(nstreams):
    soff = u32(p); ssize = u32(p+4); ns = p+8; ne = data.index(b'\x00', ns)
    name = bytes(data[ns:ne]).decode()
    if name == '#US':
        assert ssize == US_SIZE; p32(p+4, ssize + K)
    elif name in ('#GUID', '#Blob'):
        p32(p, soff + K)
    p = ne + 1
    while (p - META_FILEOFF) % 4: p += 1

# ---------- 6) CLI MetaDataSize + optional-header data directories ----------
CLI = r2o(0x2008); p32(CLI+12, u32(CLI+12) + K)
e_lfanew = u32(0x3c); dd = e_lfanew + 4 + 20 + 96
assert u32(dd+8) == IMPORT_RVA and u32(dd+48) == DEBUG_RVA
p32(dd+8, IMPORT_RVA + K); p32(dd+48, DEBUG_RVA + K)

# ---------- 7) debug entries + import descriptor + IAT/ILT ----------
assert r2o(DEBUG_RVA) + K < INS and r2o(IMPORT_RVA) + K < INS
dbg = r2o(DEBUG_RVA) + K
for ei in range(2):
    eo = dbg + ei*28
    p32(eo+20, u32(eo+20) + K); p32(eo+24, u32(eo+24) + K)
imp = r2o(IMPORT_RVA) + K
assert u32(imp) == 0x1d8fc and u32(imp+12) == 0x1d916 and u32(imp+16) == 0x2000
p32(imp, 0x1d8fc + K); p32(imp+12, 0x1d916 + K)
for o in (0x200, r2o(0x1d8fc) + K):
    assert u32(o) == 0x1d908, hex(o); p32(o, 0x1d908 + K)

# ---------- 8) new TryRestart body ----------
a = Asm()
a.e(0x02); a.e(0x28); a.tok(T_CANRESTART)
a.br(0x2d, 'Ltry'); a.e(0x16, 0x2a)
a.lab('Ltry'); a.e(0x00)                     # nop
try_off = len(a)
a.e(0x72); a.tok(TOK["UnityEngine.Time"])
a.e(0x28); a.tok(T_TYPE)
a.e(0x72); a.tok(TOK["timeScale"])
a.e(0x28); a.tok(T_ACC_PROP)
a.e(0x14)                                    # ldnull (static prop)
a.e(0x22); a.code.extend(struct.pack('<f', 1.0))   # ldc.r4 1.0
a.e(0x8c); a.tok(TY_SINGLE)                  # box Single
a.e(0x14)                                    # ldnull index
a.e(0x6f); a.tok(T_PI_SETVALUE)
# marker: SessionManager.currentRestartLevel = "InstantRestart"
a.e(0x72); a.tok(TOK["SessionManager"])
a.e(0x28); a.tok(T_TYPE); a.e(0x28); a.tok(T_FINDOBJ)
a.e(0x72); a.tok(TOK["currentRestartLevel"])
a.e(0x72); a.tok(TOK["InstantRestart"])
a.e(0x28); a.tok(T_SET); a.e(0x26)           # pop bool
# SceneManager.LoadScene("Level_A") via AccessTools.Method(..., new[]{typeof(Type)}, null)
a.e(0x72); a.tok(TOK["UnityEngine.SceneManagement.SceneManager"])
a.e(0x28); a.tok(T_TYPE)
a.e(0x72); a.tok(TOK["LoadScene"])
a.e(0x17); a.e(0x8d); a.tok(TY_TYPE)         # newarr Type[1]
a.e(0x25); a.e(0x16)                         # dup, 0
a.e(0xd0); a.tok(TY_TYPE)                    # ldtoken System.Type
a.e(0x28); a.tok(T_GETTYPEFROMHANDLE)
a.e(0xa2)                                    # stelem.ref
a.e(0x14)                                    # ldnull generics
a.e(0x28); a.tok(T_ACC_METHOD)
a.e(0x14)                                    # ldnull obj (static)
a.e(0x17); a.e(0x8d); a.tok(TY_OBJECT)       # newarr object[1]
a.e(0x25); a.e(0x16)
a.e(0x72); a.tok(TOK["Level_A"])
a.e(0xa2)                                    # stelem.ref
a.e(0x6f); a.tok(T_INVOKE); a.e(0x26)        # pop result
a.e(0x17); a.e(0x0b)                         # 1, stloc.1
a.br(0xde, 'Lend')
a.lab('Lhandler')
a.e(0x0c); a.e(0x28); a.tok(T_GET_LOG)
a.e(0x72); a.tok(TOK_FAILED)
a.e(0x08); a.e(0x6f); a.tok(T_EX_MSG); a.e(0x28); a.tok(T_CONCAT); a.e(0x6f); a.tok(T_LOGERROR)
a.e(0x16); a.e(0x0b)
a.br(0xde, 'Lend')
a.lab('Lend'); a.e(0x07, 0x2a)
code_tr = a.done()
try_len = a.labels['Lhandler'] - try_off
hdl_len = a.labels['Lend'] - a.labels['Lhandler']
assert try_len < 256 and hdl_len < 256, (try_len, hdl_len)
eh = bytes([0x01, 0x10, 0x00, 0x00]) + struct.pack('<HHBHB', 0, try_off, try_len, a.labels['Lhandler'], hdl_len) + struct.pack('<I', 0x01000016)
hdr_tr = struct.pack('<HHII', 0x301b, 8, len(code_tr), 0x11000013)
body_tr = hdr_tr + code_tr
body_tr += b'\x00' * ((4 - len(body_tr) % 4) % 4)
body_tr += eh
print("TryRestart: code", len(code_tr), "try", try_off, try_len, "hdl", a.labels['Lhandler'], hdl_len, "body", len(body_tr))

# ---------- 9) Tick append block ----------
b = Asm()
b.e(0x72); b.tok(TOK["SessionManager"])
b.e(0x28); b.tok(T_TYPE); b.e(0x28); b.tok(T_FINDOBJ)   # [sm]
b.e(0x25); b.br(0x2d, 'Lhave'); b.e(0x26, 0x2a)         # dup; brtrue; pop; ret
b.lab('Lhave')
b.e(0x25)                                              # dup -> [sm, sm]
b.e(0x72); b.tok(TOK["currentRestartLevel"])
b.e(0x28); b.tok(T_GET)                                # [sm, val]
b.e(0x74); b.tok(TY_STRING)                            # castclass string
b.e(0x72); b.tok(TOK["InstantRestart"])
b.e(0x28); b.tok(T_STR_EQ)                             # [sm, bool]
b.br(0x2c, 'Ldone'); b.e(0x26)                         # brfalse -> [sm]; pop
b.e(0x02); b.e(0x7b); b.tok(F_MGRTYPE); b.br(0x2c, 'Lret')   # _managerType null? -> ret
b.e(0x02); b.e(0x7b); b.tok(F_MANAGER); b.e(0x28); b.tok(T_ISALIVE); b.br(0x2c, 'Lret')
# clear marker
b.e(0x72); b.tok(TOK["SessionManager"])
b.e(0x28); b.tok(T_TYPE); b.e(0x28); b.tok(T_FINDOBJ)
b.e(0x72); b.tok(TOK["currentRestartLevel"])
b.e(0x72); b.tok(TOK_EMPTY)
b.e(0x28); b.tok(T_SET); b.e(0x26)                     # pop
# PressToStart on fresh manager
b.e(0x02); b.e(0x7b); b.tok(F_MANAGER)
b.e(0x02); b.e(0x7b); b.tok(F_MGRTYPE)
b.e(0x72); b.tok(TOK["PressToStart"])
b.e(0x14); b.e(0x14)
b.e(0x28); b.tok(T_ACC_METHOD)
b.e(0x14); b.e(0x6f); b.tok(T_INVOKE); b.e(0x26)
b.e(0x2a)                                              # ret
b.lab('Ldone'); b.e(0x26, 0x2a)
b.lab('Lret'); b.e(0x2a)
append = b'\x00' + b.done()          # first byte = br.s operand (0)
new_tick_code = tick_code_orig[:-1] + b'\x2b' + append
hdr_tick = struct.pack('<HHII', 0x3013, 8, len(new_tick_code), 0x11000012)
body_tick = hdr_tick + new_tick_code
body_tick += b'\x00' * ((4 - len(body_tick) % 4) % 4)
print("Tick append", len(append), "new code", len(new_tick_code), "body", len(body_tick))

# ---------- 10) place bodies in extended region ----------
cave_off = (US_END + K + len(chunk) + 3) & ~3
print("cave fileoff", hex(cave_off), "RVA", hex(cave_off - TEXT_RAW + TEXT_VA))
assert r2o(0xd590) < cave_off
assert all(x == 0 for x in data[cave_off:cave_off+len(body_tr)+len(body_tick)])
off_tr = cave_off
off_tick = off_tr + ((len(body_tr) + 3) & ~3)
assert off_tick + len(body_tick) <= TEXT_RAW + TEXT_RAWSIZE + EXT, "bodies overflow extended .text"
data[off_tr:off_tr+len(body_tr)] = body_tr
data[off_tick:off_tick+len(body_tick)] = body_tick
rva_tr = off_tr - TEXT_RAW + TEXT_VA
rva_tick = off_tick - TEXT_RAW + TEXT_VA

# ---------- 11) MethodDef RVA repoint ----------
for rid, new_rva in ((71, rva_tr), (68, rva_tick)):
    row = r0.t.MethodDef.rows[rid-1]
    fo = row.struct.get_field_absolute_offset('Rva')
    assert u32(fo) == row.Rva
    p32(fo, new_rva)
    print(f"MethodDef rid {rid} ({row.Name}) RVA {row.Rva:#x} -> {new_rva:#x} (field@{fo:#x})")

# ---------- 12) final sanity + write ----------
assert len(data) == orig_len + EXT
open(DST, 'wb').write(data)
print("written", DST, len(data))
