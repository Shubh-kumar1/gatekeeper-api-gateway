const http=require('node:http')
let sent=0,active=0,failed=0
const timer=setInterval(()=>{
 if(sent>=120){clearInterval(timer);return}
 if(active>=12)return
 active++;sent++
 const req=http.get('http://127.0.0.1:18500/edge-tools/catalog',r=>{
  if(r.statusCode!==200)failed++
  r.resume()
 })
 req.setTimeout(5000,()=>req.destroy())
 req.on('error',()=>failed++)
 req.on('close',()=>active--)
},500)
process.on('beforeExit',()=>{console.log(JSON.stringify({sent,failed}));if(failed)process.exitCode=1})
