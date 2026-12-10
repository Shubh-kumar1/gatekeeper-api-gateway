import {useEffect,useId,useRef,type ReactNode} from 'react'
import {X,Terminal,ArrowUpRight} from 'lucide-react'
import {stamp} from './model'
export function Dialog({title,children,close,drawer=false}:{title:string;children:ReactNode;close:()=>void;drawer?:boolean}){
 const ref=useRef<HTMLDialogElement>(null),id=useId()
 useEffect(()=>{const d=ref.current!;d.showModal();return ()=>d.close()},[])
 return <dialog ref={ref} className={drawer?'drawer':'modal'} aria-labelledby={id} onCancel={close} onClick={e=>{if(e.target===ref.current){const b=ref.current.getBoundingClientRect();if(e.clientX<b.left||e.clientX>b.right||e.clientY<b.top||e.clientY>b.bottom)close()}}}><header><h2 id={id}>{title}</h2><button className="icon" onClick={close} aria-label="Close"><X size={17}/></button></header>{children}</dialog>
}
export function Empty({text,action,go}:{text:string;action:string;go:()=>void}){return <div className="empty"><Terminal size={22}/><strong>{text}</strong><button onClick={go}>{action}<ArrowUpRight size={14}/></button></div>}
export function Badge({value}:{value:number}){return <span className={'badge '+(value>=400?'bad':'')}><i/>{value}</span>}
export function Skeleton(){return <div aria-label="Loading data" role="status" className="skeleton">{[1,2,3,4].map(n=><i key={n}/>)}</div>}
export type Bucket={time:number;count:number;errors:number;p95:number}
export function Chart({data,select,latency}:{data:Bucket[];select:(b:Bucket)=>void;latency:boolean}){
 const width=760,height=132,values=data.map(b=>latency?b.p95:b.count),max=Math.max(10,Math.ceil(Math.max(...values)/10)*10)
 const x=(i:number)=>i*width/(data.length-1),y=(v:number)=>height-height*v/max
 const line=values.map((v,i)=>(i?'L':'M')+x(i)+' '+y(v)).join(' ')
 return <div className="chart"><div className="axis"><span>{max}</span><span>{max/2}</span><span>0</span></div><div className="plot"><svg viewBox={'0 -4 '+width+' '+(height+8)} preserveAspectRatio="none" aria-hidden="true">{[0,.5,1].map(v=><path key={v} d={'M0 '+height*v+'H'+width} stroke="#d1d8cf" strokeDasharray="3 4"/>)}<path d={line+' L'+width+' '+height+' H0Z'} fill="#dcece3"/><path d={line} fill="none" stroke="#006b58" strokeWidth="2.6" vectorEffect="non-scaling-stroke"/></svg><div className="targets">{data.map((b,i)=><button key={i} className="point" onClick={()=>select(b)} aria-label={stamp(b.time)+' '+values[i]+(latency?' milliseconds':' requests')+'; inspect requests'} title={stamp(b.time)+' · '+values[i]+(latency?' ms':' req')} />)}</div><div className="xaxis">{[0,.25,.5,.75,1].map(f=><span key={f}>{stamp(data[Math.round(f*(data.length-1))].time).slice(0,5)}</span>)}</div></div></div>
}
