"""Where the main thread's time goes in a sampled method trace: python3 trace.py file.trace [mapping.txt]"""
import sys,struct,re,collections,gzip
data=(gzip.open if sys.argv[1].endswith('gz') else open)(sys.argv[1],'rb').read()
head,_,body=data.partition(b'*end\n')
text=head.decode('utf8','replace'); methods={}; threads={}; part=''
for line in text.split('\n'):
    if line.startswith('*'): part=line; continue
    if part=='*threads' and '\t' in line: t,n=line.split('\t',1); threads[int(t)]=n
    if part=='*methods' and '\t' in line:
        p=line.split('\t'); methods[int(p[0],16)]=(p[1],p[2],p[3] if len(p)>3 else '')
names={};meth={}
if len(sys.argv)>2:
    cls=None
    for line in open(sys.argv[2],errors='replace'):
        if line.startswith('#'): continue
        if not line.startswith(' '):
            m=re.match(r'(\S+) -> (\S+):',line)
            if m: cls=m.group(2); names[cls]=m.group(1)
        elif cls:
            m=re.match(r'\s+(?:\d+:\d+:)?\S+ ([^(]+)\(.*\)(?::\d+(?::\d+)?)? -> (\S+)',line)
            if m: meth.setdefault((cls,m.group(2)),collections.OrderedDict())[m.group(1).split('.')[-1] if '.' not in m.group(1) else m.group(1)]=1
def name(i):
    c,m,s=methods.get(i,('?','?',''));
    full=names.get(c,c); ms=list(meth.get((c,m),{m:1}))
    return full+'.'+'/'.join(ms[-3:])
magic,ver,off=struct.unpack('<IHH',body[:8]); rec=struct.unpack('<H',body[16:18])[0] if ver>=3 else 10
body=body[off:]
main=next((t for t,n in threads.items() if n=='main'),1)
stack=[];self=collections.Counter();incl=collections.Counter();last=None;total=0
for i in range(0,len(body)-rec+1,rec):
    tid,mid=struct.unpack_from('<HI',body,i)
    if tid!=main: continue
    cpu=struct.unpack_from('<I',body,i+6)[0]
    if last is not None and stack:
        d=cpu-last; total+=d; self[stack[-1]]+=d
        for x in set(stack): incl[x]+=d
    last=cpu; act=mid&3; mid&=~3
    if act==0: stack.append(mid)
    elif stack:
        while stack and stack.pop()!=mid: pass
print('main thread worked %.0f ms'%(total/1000))
for title,c in (('ITSELF',self),('WITH WHAT IT CALLS',incl)):
    print(title)
    for m,n in c.most_common(int(sys.argv[3]) if len(sys.argv)>3 else 90): print('%6.1f%% %s'%(100*n/max(total,1),name(m)[:200]))
