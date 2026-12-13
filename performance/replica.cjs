const {spawn}=require('node:child_process')
const {setTimeout:wait}=require('node:timers/promises')
const assert=require('node:assert/strict')
const fs=require('node:fs')
const path=require('node:path')
const {JAVA_HOME,GATEKEEPER_GATEWAY_PASSWORD,REPLICA_JAR,TEST_DIR}=process.env
assert(GATEKEEPER_GATEWAY_PASSWORD && REPLICA_JAR && TEST_DIR && JAVA_HOME)
const base='http://127.0.0.1:18401/edge-tools/'
async function unused(port){
 const listener=require('node:net').createServer()
 await new Promise((resolve,reject)=>{
   listener.once('error',reject)
   listener.listen(port,'127.0.0.1',()=>listener.close(resolve))
 })
}
async function check(mode,redis,kafka){
 const log=path.join(TEST_DIR,mode+'.log')
 const fd=fs.openSync(log,'w')
 const app=spawn(path.join(JAVA_HOME,'bin','java'),['-Xmx150m','-XX:ActiveProcessorCount=2','-jar',REPLICA_JAR,
   '--server.port=18401','--server.address=127.0.0.1','--management.server.port=19401',
   '--spring.kafka.admin.auto-create=false','--spring.kafka.listener.auto-startup=false'],
   {windowsHide:true,stdio:['ignore',fd,fd],env:{...process.env,
    GATEKEEPER_MANAGEMENT_URL:'http://127.0.0.1:18300',
    GATEKEEPER_ALLOWED_UPSTREAMS:'1=http://127.0.0.1:18303',
    GATEKEEPER_OUTBOX_NAMESPACE:'performance',
    GATEKEEPER_KEY_ROUTES:'1:secure-clock',
    SPRING_DATA_REDIS_URL:'redis://127.0.0.1:'+redis,
    GATEKEEPER_KAFKA_SERVERS:'127.0.0.1:'+kafka}})
 fs.closeSync(fd)
 const exit=new Promise(resolve=>app.once('exit',resolve))
 try{
   for(let n=0;n<75;n++){
     if(app.exitCode!==null)throw Error('Replica startup failed')
     try{if((await fetch('http://127.0.0.1:18401/health')).ok)break}catch{}
     await wait(1000)
   }
   await wait(1300)
   const r=await fetch(base+'bench',{signal:AbortSignal.timeout(6000)})
   const text=await r.text()
   if(mode==='redis-offline'){
     assert.equal(r.status,503)
     assert.match(text,/policy unavailable/i)
   }else{
     assert.equal(r.status,200)
     assert.match(text,/blue/)
   }
   if(mode==='broker-offline'){
     await wait(3000)
     assert.match(fs.readFileSync(log,'utf8'),/Outbox delivery deferred/)
   }
   if(mode==='restored'){
     const child=spawn(process.execPath,[path.join(__dirname,'races.cjs')],{stdio:'inherit',windowsHide:true})
     assert.equal(await new Promise(resolve=>child.once('exit',resolve)),0)
   }
   console.log(mode,r.status)
 }finally{
   if(app.exitCode===null)app.kill()
   await exit
 }
}
async function run(){
 for (const port of [18401,19401,19402,19403])await unused(port)
 await check('redis-offline',19402,19092)
 await check('broker-offline',6379,19403)
 await check('restored',6379,19092)
}
run().catch(err=>{console.error(err);process.exitCode=1})
