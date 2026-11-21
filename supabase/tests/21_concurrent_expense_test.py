#!/usr/bin/env python3
"""Exercise two simultaneous v2 requests, only in the disposable test DB."""
import concurrent.futures
import os
import re
import subprocess
import threading
name = os.environ.get('DARMON_TEST_DB', '')
if not re.fullmatch(r'darmon_test_[0-9]+_[0-9]+', name):
    raise SystemExit('Refusing to run outside disposable test database')
claims = '{"sub":"00000000-0000-0000-0000-0000000000c1","role":"authenticated"}'
ident = '00000000-0000-0000-0000-000000000411'
branch = '00000000-0000-0000-0000-0000000000b1'
def sql(command):
    return subprocess.run(['sudo','-n','-u','postgres','psql','-X','-q','-A','-t','-v','ON_ERROR_STOP=1','-d',name,'-c',command],capture_output=True,text=True,timeout=30)
barrier = threading.Barrier(2)
def call(_):
    barrier.wait(timeout=10)
    return sql(f"begin; set local role authenticated; select set_config('request.jwt.claims','{claims}',true); "
      f"select public.create_pharmacy_expense_v2('{ident}','{branch}','Rent','',12345,'2026-01-01T00:00:00Z',null,null,'operating','2026-01'); commit;")
with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
    results=list(pool.map(call,range(2)))
if any(r.returncode for r in results) or sorted(r.stdout.strip().splitlines()[-1] for r in results)!=['created','duplicate']:
    raise SystemExit('Unexpected results: '+repr([(r.returncode,r.stdout,r.stderr) for r in results]))
check=sql(f"select count(*),min(cash_flow_kind),min(period_month) from public.pharmacy_expenses where id='{ident}'")
if check.returncode or check.stdout.strip()!='1|operating|2026-01':
    raise SystemExit('Incorrect final state '+check.stdout+check.stderr)
print('OK: concurrent expense retries -> created + duplicate, one complete record')
