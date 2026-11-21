#!/usr/bin/env python3
"""Parallel lookup rate-limit check on the disposable database only."""
import concurrent.futures
import datetime
import os
import re
import subprocess
import threading

name = os.environ.get('DARMON_TEST_DB', '')
if not re.fullmatch(r'darmon_test_[0-9]+_[0-9]+', name):
    raise SystemExit('Refusing to run outside disposable test database')
user='00000000-0000-0000-0000-0000000000c3'
staff='00000000-0000-0000-0000-0000000000d3'
branch='00000000-0000-0000-0000-0000000000b1'
claims=f'{{"sub":"{user}","role":"authenticated"}}'

def sql(statement):
    return subprocess.run(['sudo','-n','-u','postgres','psql','-X','-q','-A','-t',
        '-v','ON_ERROR_STOP=1','-d',name,'-c',statement],capture_output=True,text=True,timeout=30)

start=datetime.datetime.now(datetime.timezone.utc).strftime('%Y-%m-%d %H:%M')
setup=sql(f"insert into public.loyalty_lookup_limits(staff_id,minute_start,attempts) values ('{staff}',date_trunc('minute',clock_timestamp()),25) on conflict(staff_id,minute_start) do update set attempts=25")
if setup.returncode: raise SystemExit('Setup failed: '+setup.stderr)
barrier=threading.Barrier(10)
def attempt(_):
    barrier.wait(timeout=10)
    return sql(f"begin; set local role authenticated; select set_config('request.jwt.claims','{claims}',true); "
        f"select count(*) from public.lookup_loyalty_card('{branch}','darmoncust:v1:dddddddddddddddddddddddddddddddd'); commit;")
with concurrent.futures.ThreadPoolExecutor(max_workers=10) as pool:
    results=list(pool.map(attempt, range(10)))
end=datetime.datetime.now(datetime.timezone.utc).strftime('%Y-%m-%d %H:%M')
if start!=end:
    print('SKIP: minute changed during concurrent limit test; re-run for a conclusive result')
else:
    success=[x for x in results if x.returncode==0]
    blocked=[x for x in results if x.returncode!=0 and 'rate limited' in x.stderr]
    if len(success)!=5 or len(blocked)!=5:
        raise SystemExit('Expected 5 success + 5 blocked: '+repr([(x.returncode,x.stdout,x.stderr) for x in results]))
    state=sql(f"select attempts,(select count(*) from public.loyalty_lookup_audit where staff_id='{staff}') from public.loyalty_lookup_limits where staff_id='{staff}' and minute_start=date_trunc('minute',clock_timestamp())")
    if state.returncode or state.stdout.strip()!='30|5': raise SystemExit('Invalid final state: '+state.stdout+state.stderr)
    print('OK: 10 parallel lookups with 5 slots remaining -> 5 allowed, 5 blocked, 5 audit entries')
