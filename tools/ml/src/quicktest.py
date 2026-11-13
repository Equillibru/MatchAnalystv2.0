import sys, os, time, math, pickle
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from data import load_all
from model_setup import *
from engine import Engine
t=time.time()
allm, res, cst, pairs, unres = load_all()
print('load', time.time()-t)
pickle.dump(allm, open('/home/claude/ml/data/_cache_matches.pkl','wb'))
club=[m for m in allm if m['comp'] in CLUB_POOLS]
e=Engine(initial_state())
t=time.time()
from data import eday
recs=run(e, club, record_from=eday('2005-07-01'), end_day=eday('2018-07-01'))
print('run', time.time()-t, len(recs))
ll=0;lo=0;n=0
for r in recs:
    ll-=math.log(r['raw'][r['y']]); n+=1
    po=r['raw'][3]; y=1 if r['m']['hg']+r['m']['ag']>=3 else 0
    lo-=math.log(po if y else 1-po)
print(ll/n, lo/n)
