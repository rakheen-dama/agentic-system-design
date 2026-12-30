import json,sys
for l in open(sys.argv[1]):
    r=json.loads(l)
    if len(sys.argv)>2 and r['version'] not in sys.argv[2:]: continue
    print(r['version'],r['case'],r['outcome'],r['wrong'])
    for p,t in r['log']: print('   ',p,'|',' '.join(t.split())[:330])
