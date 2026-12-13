export type Route = {id:number; routeId:string; name:string; pathPattern:string; targetBaseUrl:string; active:boolean; allowedMethods:string[]; requestsPerMinute:number|null; [field:string]:unknown}
export type Entry = {id:string; time:number; path:string; method:string; service:string; status:number; ms:number; headers:Record<string,string>; responseHeaders:Record<string,string>; body:string; response:string; ttfb:number; release?:string; cache?:string; traceId?:string; circuit?:string; attempts?:number; metadataOnly?:boolean; browserMs?:number}
export function hostname(url:string){try{return new URL(url).hostname}catch{return url}}
export const percentile=(values:number[],p:number)=>values.length?[...values].sort((a,b)=>a-b)[Math.ceil(values.length*p)-1]:0
export function stamp(t:number){return new Date(t).toLocaleTimeString('en-GB',{hour12:false})}
export function matches(r:Route,path:string){return r.pathPattern===path || (r.pathPattern.endsWith('/**') && (path===r.pathPattern.slice(0,-3)||path.startsWith(r.pathPattern.slice(0,-2))))}
export async function management(path:string,token:string,method='GET',data?:unknown){
  const res=await fetch('/api/'+path,{method,headers:{'Content-Type':'application/json',...(token?{Authorization:'Bearer '+token}:{})},body:data===undefined?undefined:JSON.stringify(data),signal:AbortSignal.timeout(12000)})
  if(!res.ok){const e=await res.json().catch(()=>null);throw Error(e?.message||'Management API returned HTTP '+res.status)}
  return res.status===204?null:res.json()
}
export function curl(e:Entry,gatewayOrigin:string){const q=(s:string)=>"'"+s.replaceAll("'","'\"'\"'")+"'";return ['curl -X '+e.method,q(gatewayOrigin+e.path),...Object.entries(e.headers).map(([k,v])=>'-H '+q(k+': '+v)),...(e.body?['--data-raw '+q(e.body)]:[])].join(' ')}
