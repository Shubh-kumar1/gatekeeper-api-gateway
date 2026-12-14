"""Disposable loopback failover tests. Run with Python 3.11+."""
import os, socket, subprocess as sp, tempfile, time, uuid, sys
from pathlib import Path
from contextlib import contextmanager

HOST = '127.0.0.1'
children = []
def start(args, directory, log):
    with open(directory/log,'ab') as output:
        child = sp.Popen(args,cwd=directory,stdout=output,stderr=sp.STDOUT)
    children.append(child)
    return child

def stop(p):
    if p.poll() is None:
        p.kill()
    p.wait(timeout=15)

def wait_for(probe, seconds=60):
    end=time.monotonic()+seconds
    while time.monotonic()<end:
        try:
            value=probe()
            if value:
                return value
        except (OSError, sp.SubprocessError):
            pass
        time.sleep(.4)
    raise TimeoutError('Dependency did not become ready')

@contextmanager
def cluster(ports):
    for port in ports:
        with socket.socket() as s:
            s.bind((HOST,port))
    with tempfile.TemporaryDirectory(prefix='gk-cluster-') as tmp:
        root=Path(tmp)
        try:
            yield root
        except Exception:
            for log in root.glob('**/*.log'):
                if log.name.startswith('node'):
                    print(log.name,log.read_bytes()[-600:].decode(errors='replace'))
            raise
        finally:
            for child in reversed(children):
                stop(child)
            children.clear()

def redis():
    bin=Path(os.environ['REDIS_BIN'])
    def command(port,*args):
        return sp.check_output([bin/'redis-cli.exe','--raw','-p',str(port),*args],
            text=True,stderr=sp.DEVNULL,timeout=4).strip()
    with cluster(range(19601,19606)) as root:
        for port in range(19601,19606):
            d=root/str(port)
            d.mkdir()
            config=f'port {port}\nbind {HOST}\ndir .\n'
            if port<19603:
                config+='appendonly yes\nappendfsync always\nrepl-diskless-sync-delay 0\n'
                if port==19602:
                    config+='replicaof 127.0.0.1 19601\n'
            else:
                config+='sentinel monitor gatekeeper 127.0.0.1 19601 2\nsentinel down-after-milliseconds gatekeeper 2000\nsentinel failover-timeout gatekeeper 15000\n'
            (d/'local.conf').write_text(config)
            start([bin/'redis-server.exe','local.conf']+(['--sentinel'] if port>=19603 else []),d,'node.log')
        marker=uuid.uuid4().hex
        wait_for(lambda:command(19601,'SET','check',marker)=='OK')
        wait_for(lambda:command(19602,'GET','check')==marker)
        wait_for(lambda:'num-other-sentinels\n2' in command(19603,'sentinel','master','gatekeeper'))
        def discovered(port):
            info=command(port,'sentinel','replicas','gatekeeper')
            return '19602' in info and 'master-link-status\nok' in info
        wait_for(lambda:all(discovered(port) for port in range(19603,19606)))
        time.sleep(3)
        if os.environ.get('GATEWAY_CHECK_JAR'):
            for port in (19606,19607):
                with socket.socket() as s:
                    s.bind((HOST,port))
            java=Path(os.environ['JAVA_HOME'])/'bin/java.exe'
            start([java,'-Xmx180m','-XX:ActiveProcessorCount=2','-jar',os.environ['GATEWAY_CHECK_JAR'],
                   '--spring.profiles.active=prod,sentinel','--server.port=19606','--server.address=127.0.0.1','--management.server.port=19607',
                   '--management.endpoint.health.probes.add-additional-paths=true',
                   '--spring.kafka.listener.auto-startup=false','--spring.kafka.admin.auto-create=false',
                   '--spring.data.redis.sentinel.master=gatekeeper',
                   '--spring.data.redis.sentinel.nodes=127.0.0.1:19603,127.0.0.1:19604,127.0.0.1:19605',
                   '--GATEKEEPER_OUTBOX_NAMESPACE=sentinel-test'],root,'node-gateway.log')
            from urllib.request import urlopen
            import json
            def live():
                with urlopen('http://127.0.0.1:19606/readyz', timeout=3) as r:
                    if json.load(r).get('status')!='UP':
                        return False
                with urlopen('http://127.0.0.1:19606/edge-tools/catalog', timeout=5) as r:
                    return json.load(r).get('release')=='blue'
            wait_for(live)
            wait_for(lambda:int(command(19601,'LLEN','gateway:traffic:1'))>0)
        stop(children[0])
        t=time.monotonic()
        wait_for(lambda:all(command(p,'sentinel','get-master-addr-by-name','gatekeeper').endswith('19602') for p in range(19603,19606)))
        assert command(19602,'GET','check')==marker
        assert command(19602,'SET','after','ok')=='OK'
        if os.environ.get('GATEWAY_CHECK_JAR'):
            command(19602,'DEL','gateway:traffic:1')
            wait_for(live)
            wait_for(lambda:command(19602,'LLEN','gateway:traffic:1')!='0')
            print('Gateway readiness + forwarding + promoted Redis write verified')
        print('Sentinel promotion + marker + new write OK',round(time.monotonic()-t,2),'seconds')


def kafka():
    cp=os.environ['BROKER_CP']
    java=Path(os.environ['JAVA_HOME'])/'bin'
    cmd=[java/'java.exe','-Xmx180m','-XX:ActiveProcessorCount=2','-XX:+UseSerialGC','-cp',cp]
    voters=','.join(f'{n}@127.0.0.1:{19710+n}' for n in (1,2,3))
    import base64
    cluster_id=base64.urlsafe_b64encode(uuid.uuid4().bytes).decode().rstrip('=')
    with cluster([19701,19702,19703,19711,19712,19713]) as root:
        sp.run([java/'javac.exe','-proc:none','-cp',cp,'-d',root,Path(__file__).with_name('Quorum.java')],check=True)
        for n in (1,2,3):
            d=root/str(n)
            d.mkdir()
            config=Path(__file__).with_name('drill.properties').read_text()
            config=config.replace('node.id=1',f'node.id={n}').replace('1@127.0.0.1:19493',voters)
            config=config.replace('19492',str(19700+n)).replace('19493',str(19710+n))
            config=config.replace('replication.factor=1','replication.factor=3').replace('min.isr=1','min.isr=2')
            (d/'broker.properties').write_text(config)
            sp.run(cmd+['kafka.tools.StorageTool','format','-t',cluster_id,'-c','broker.properties'],
                   cwd=d,check=True,stdout=sp.DEVNULL,stderr=sp.DEVNULL)
        for n in (1,2,3):
            start(cmd+['kafka.Kafka','broker.properties'],root/str(n),'node.log')
        def reachable(port):
            with socket.create_connection((HOST,port),timeout=.5):
                return True
        wait_for(lambda:all(reachable(port) for port in (19701,19702,19703)))
        with open(root/'node-client.log','wb') as log:
            client=sp.Popen(cmd[:-1]+[str(root)+os.pathsep+cp,'Quorum'],stdin=sp.PIPE,stdout=sp.PIPE,stderr=log,text=True)
            children.append(client)
            leader=int(client.stdout.readline())
            assert leader in (1,2,3)
            stop(children[leader-1])
            t=time.monotonic()
            output,_=client.communicate('stopped\n',timeout=150)
            assert client.returncode==0, 'Kafka verification failed'
            print('Stopped leader',leader,output.strip(),round(time.monotonic()-t,2),'seconds')

if __name__=='__main__':
    for name in sys.argv[1:] or ['redis','kafka']:
        {'redis':redis,'kafka':kafka}[name]()
