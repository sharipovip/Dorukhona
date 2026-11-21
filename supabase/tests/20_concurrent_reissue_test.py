#!/usr/bin/env python3
"""Race test, only against the disposable DB created by run_sql_test.sh."""
import concurrent.futures
import os
import re
import subprocess
import threading

name = os.environ.get('DARMON_TEST_DB', '')
if not re.fullmatch(r'darmon_test_[0-9]+_[0-9]+', name):
    raise SystemExit('Refusing to run outside disposable test database')
claims = '{"sub":"00000000-0000-0000-0000-0000000000c1","role":"authenticated"}'
customer = '00000000-0000-0000-0000-000000000301'
branch = '00000000-0000-0000-0000-0000000000b1'
old = 'darmoncust:v1:77777777777777777777777777777777'
new = ['darmoncust:v1:88888888888888888888888888888888',
       'darmoncust:v1:99999999999999999999999999999999']
requests = ['00000000-0000-0000-0000-000000000302', '00000000-0000-0000-0000-000000000303']

def sql(command):
    return subprocess.run(['sudo', '-n', '-u', 'postgres', 'psql', '-X', '-q', '-A', '-t',
        '-v', 'ON_ERROR_STOP=1', '-d', name, '-c', command], capture_output=True, text=True, timeout=30)

def auth(query):
    return f"begin; set local role authenticated; select set_config('request.jwt.claims','{claims}',true); {query}; commit;"

setup = sql(auth(f"select public.register_loyalty_customer('{customer}','{branch}','A','B','992900000001',1990,'unspecified','network','{old}',true)"))
if setup.returncode != 0:
    raise SystemExit('Fixture setup failed: ' + setup.stderr)

barrier = threading.Barrier(2)
def submit(index):
    barrier.wait(timeout=10)
    return sql(auth(f"select public.reissue_loyalty_card('{customer}','{requests[index]}',1,'{new[index]}',true)"))
with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
    outputs = list(pool.map(submit, [0, 1]))
successes = [p for p in outputs if p.returncode == 0 and '"status": "created"' in p.stdout]
failures = [p for p in outputs if p.returncode != 0 and 'card version conflict' in p.stderr]
if len(successes) != 1 or len(failures) != 1:
    raise SystemExit('Expected one success and one version conflict: ' + repr([(p.returncode, p.stdout, p.stderr) for p in outputs]))
check = sql(f"select version,(select count(*) from public.loyalty_card_reissues where customer_id='{customer}'),"
            f"(select count(*) from public.loyalty_used_tokens where customer_id='{customer}') "
            f"from public.loyalty_card_tokens where customer_id='{customer}';")
if check.returncode != 0 or check.stdout.strip() != '2|1|2':
    raise SystemExit('Incorrect final state: ' + check.stdout + check.stderr)
print('OK: concurrent reissues -> one succeeds, one conflicts; version 2, one event, two reserved tokens')
