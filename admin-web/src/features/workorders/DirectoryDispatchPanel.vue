<script setup lang="ts">
import {computed,onMounted,onUnmounted,ref,watch} from 'vue'
import {ElMessageBox} from 'element-plus'
import {httpClient} from '@/shared/http/client'
import {ApiError} from '@/shared/http/create-client'
import AmapLocationMap from '../materials/AmapLocationMap.vue'
import AccidentDistrictReview from './AccidentDistrictReview.vue'
import type {WorkOrder} from './work-orders'
interface Point{latitude:number;longitude:number}
interface Entry{id:number;name:string;address:string;contactPhone:string|null;districtId:number;district:string;metres?:number|null;seconds?:number|null;distanceStatus?:string}
interface DistanceResult{queryId:string;status:string;processed:number;total:number;message:string;pickupAddress?:string;expiresAt:string;shops:{page:number;size:number;total:number;records:Entry[]}}
interface Choice{token:string;candidate:{address:string;point:Point;status:string;mock:boolean}}
const props=defineProps<{caseId:string;planId?:string;pickupReady:boolean;pickupPending?:boolean;pickupAddress?:string;accidentReady:boolean;disabled?:boolean;order?:WorkOrder}>()
const emit=defineEmits<{changed:[order?:WorkOrder];relocate:[]}>()
const base=computed(()=>`/maps/cases/${props.caseId}/workshop-directory`)
const query=ref(''),page=ref(1),total=ref(0),rows=ref<Entry[]>([]),busy=ref(false),loading=ref(false),error=ref('')
const selected=ref<Entry>(),choices=ref<Choice[]>([]),token=ref(''),showLocationEditor=ref(false),correction=ref<Point>(),requestKey=ref(crypto.randomUUID())
const chosen=computed(()=>choices.value.find(c=>c.token===token.value))
const blockingReasons=computed(()=>{
 const reasons:string[]=[]
 if(!props.accidentReady)reasons.push('事故区县尚未保存，请核实并保存实际事故发生的区县。')
 if(!props.pickupReady||!props.planId)reasons.push('接车位置尚未定位或已过期，请重新定位接车位置。')
 if(!selected.value)reasons.push('尚未选择维修门店。')
 else if(!chosen.value||chosen.value.candidate.mock||chosen.value.candidate.status!=='REQUIRES_CONFIRMATION')reasons.push('门店位置尚未核验，请选择明确位置或核验地图校正点。')
 if(props.disabled||busy.value)reasons.push('正在处理定位或提交，请等待完成。')
 return reasons
})
const canDispatch=computed(()=>blockingReasons.value.length===0)
const comparison=ref<DistanceResult>(),distanceLoading=ref(false),distanceError=ref('')
let generation=0,searchGeneration=0,distanceGeneration=0,disposed=false,distanceTimer:ReturnType<typeof setTimeout>|undefined
function distanceLabel(entry:Entry){return entry.metres!=null?(entry.metres/1000).toFixed(2)+' km':!comparison.value?'定位后测距':entry.distanceStatus==='PENDING'?'待测距':'距离未知'}
function scheduleDistance(){clearTimeout(distanceTimer);if(!disposed&&comparison.value?.status==='RUNNING')distanceTimer=setTimeout(()=>void advanceDistances(),500)}
async function startDistances(){
 const current=++distanceGeneration;clearTimeout(distanceTimer);comparison.value=undefined;distanceError.value='';distanceLoading.value=false;searchGeneration++;rows.value=[];page.value=1
 if(props.pickupPending){loading.value=false;return}
 if(!props.planId||!props.pickupReady){await search();return}
 distanceLoading.value=true
 try{const value=(await httpClient.post(`${base.value}/distance-queries`,{planId:props.planId})).data.data as DistanceResult
  if(disposed||current!==distanceGeneration)return
  comparison.value=value;await search();scheduleDistance()
 }catch(e){if(!disposed&&current===distanceGeneration)distanceError.value=e instanceof Error?e.message:'道路测距启动失败，请重试'}
 finally{if(current===distanceGeneration)distanceLoading.value=false}
}
async function advanceDistances(resume=false){
 if(disposed||distanceLoading.value||!comparison.value)return
 if(busy.value||props.disabled||props.pickupPending){scheduleDistance();return}
 if(!resume&&comparison.value.status!=='RUNNING')return
 clearTimeout(distanceTimer);const current=distanceGeneration,view=searchGeneration,id=comparison.value.queryId
 const requestQuery=query.value.trim(),requestPage=page.value;distanceLoading.value=true;distanceError.value=''
 try{const value=(await httpClient.post(`${base.value}/distance-queries/${id}/advance`,{expectedProcessed:comparison.value.processed,resume},{params:{query:requestQuery,page:requestPage,size:20},timeout:85000})).data.data as DistanceResult
  if(disposed||current!==distanceGeneration)return
  comparison.value=value
  if(view===searchGeneration&&requestQuery===query.value.trim()&&requestPage===page.value){rows.value=value.shops.records;total.value=value.shops.total}
  else await search(page.value)
  scheduleDistance()
 }catch(e){if(!disposed&&current===distanceGeneration)distanceError.value=e instanceof Error?e.message:'道路测距中断，请明确继续'}
 finally{if(current===distanceGeneration)distanceLoading.value=false}
}
async function resumeDistances(){if(comparison.value)await advanceDistances(true);else await startDistances()}
const cleanName=(name:string)=>name.startsWith('【待核验】')?name.slice(5):name
function clearSelection(){generation++;selected.value=undefined;choices.value=[];token.value='';showLocationEditor.value=false;correction.value=undefined;requestKey.value=crypto.randomUUID()}
async function search(next=1){
 if(busy.value||props.pickupPending)return
 const current=++searchGeneration;loading.value=true;error.value=''
 try{
  if(comparison.value){const value=(await httpClient.get(`${base.value}/distance-queries/${comparison.value.queryId}`,{params:{query:query.value.trim(),page:next,size:20}})).data.data as DistanceResult
   if(disposed||current!==searchGeneration||value.processed<comparison.value.processed)return
   comparison.value=value;rows.value=value.shops.records;total.value=value.shops.total
  }else{const value=(await httpClient.get(base.value,{params:{query:query.value.trim(),page:next,size:20}})).data.data as {records:Entry[];total:number};if(disposed||current!==searchGeneration)return;rows.value=value.records;total.value=value.total}
  page.value=next
 }
 catch(e){if(!disposed&&current===searchGeneration){rows.value=[];error.value=e instanceof Error?e.message:'候选网点读取失败，请重试'}}finally{if(current===searchGeneration)loading.value=false}
}
async function choose(entry:Entry,point?:Point){
 if(busy.value||props.disabled)return
 clearSelection();selected.value=entry;busy.value=true;error.value='';const current=generation
 try{const value=(await httpClient.post(`${base.value}/prepare`,{sourceShopId:entry.id,point:point??null},{timeout:20000})).data.data as {choices:Choice[]};if(disposed||current!==generation)return;choices.value=value.choices;const valid=value.choices.filter(c=>!c.candidate.mock&&c.candidate.status==='REQUIRES_CONFIRMATION');if(valid.length===1)token.value=valid[0]!.token;if(!value.choices.length){showLocationEditor.value=true;error.value='未找到明确的门店位置，请补充位置后派单。'}}
 catch(e){if(!disposed&&current===generation)error.value=e instanceof Error?e.message:'门店定位失败，未自动重试'}finally{if(!disposed&&current===generation)busy.value=false}
}
function pick(point:Point){correction.value=point;token.value=''}
async function correct(){if(selected.value&&correction.value)await choose(selected.value,correction.value)}
async function dispatch(confirmPossibleDuplicate=false,duplicateReason:string|null=null){
 if(!canDispatch.value||!selected.value||!props.planId)return
 busy.value=true;error.value=''
 try{const result=(await httpClient.post(`${base.value}/dispatch`,{planId:props.planId,sourceShopId:selected.value.id,shopLocationToken:token.value,verified:true,confirmPossibleDuplicate,duplicateReason},{headers:{'Idempotency-Key':requestKey.value}})).data.data as WorkOrder;emit('changed',result)}
 catch(e){
  if(e instanceof ApiError&&e.code==='POSSIBLE_DUPLICATE'&&!confirmPossibleDuplicate){try{const answer=await ElMessageBox.prompt('该车主在此网点存在短期案件，请核实后填写继续派单原因','疑似重复案件',{inputValidator:value=>Boolean(value.trim())||'原因必填'});busy.value=false;await dispatch(true,answer.value.trim())}catch{/* Keep the selected shop when the user cancels. */}}
  else error.value=e instanceof Error?e.message:'派单结果未确认，请刷新案件核对；重试使用原操作标识'
 }finally{busy.value=false}
}
watch(token,()=>{requestKey.value=crypto.randomUUID()})
watch(()=>[props.caseId,props.planId,props.pickupPending],()=>{clearSelection();busy.value=false;error.value='';if(!disposed)void startDistances()})
watch(()=>props.pickupReady,value=>{if(value&&props.planId&&!comparison.value&&!distanceLoading.value)void startDistances()})
onMounted(()=>void startDistances())
onUnmounted(()=>{disposed=true;generation++;searchGeneration++;distanceGeneration++;clearTimeout(distanceTimer)})
</script>

<template>
 <section class="directory-dispatch" aria-label="深圳候选网点选择与派单" :aria-busy="busy||loading">
  <header><div><h4>深圳候选维修网点</h4><p>云端已导入 {{ total }} 家匹配门店。包含待核验、停用资料；选店后确认实际维修能力和承接意愿，仅为本案登记，不会批量启用。</p></div></header>
  <form class="search" @submit.prevent="search()"><label>搜索网点<input v-model="query" maxlength="100" placeholder="门店名称、区县、地址或公开电话" :disabled="busy"></label><button type="submit" :disabled="busy||loading||pickupPending">{{ loading?'正在读取…':'搜索网点' }}</button></form>
  <p v-if="!accidentReady" role="status">请先在本页上方核实并保存事故区县，再确认派单；仍可浏览和核对门店。</p>
  <p v-if="!pickupReady" role="status">请先完成上方接车位置定位；候选门店不受合作网点数量为零的限制。</p>
  <p v-if="comparison&&(comparison.pickupAddress||pickupAddress)&&!pickupPending" class="pickup-origin">测距起点：{{ comparison.pickupAddress||pickupAddress }}</p>
  <div class="distance-progress" role="status"><span v-if="pickupPending">接车地点已更改，等待新位置定位完成…</span><span v-else-if="comparison&&comparison.processed<comparison.total">{{ comparison.status==='BLOCKED'||distanceError?'测距已暂停':'正在测距' }} {{ comparison.processed }} / {{ comparison.total }} · 已测距离由近到远</span><span v-else-if="comparison">按接车地点驾车距离由近到远 · {{ comparison.processed }} / {{ comparison.total }} 家已处理</span><span v-else-if="distanceLoading">正在准备道路测距…</span><span v-else>接车地点定位后自动按驾车距离排序</span></div>
  <p v-if="comparison?.message||distanceError" class="distance-failure" role="alert">{{ distanceError||comparison?.message }} <button class="dispatch-confirm" type="button" :disabled="busy||distanceLoading" @click="resumeDistances">继续测距</button></p>
  <div class="entries"><button v-for="entry in rows" :key="entry.id" type="button" :disabled="busy||disabled" :aria-pressed="selected?.id===entry.id" @click="choose(entry)"><span><strong>{{ cleanName(entry.name) }}</strong><small>{{ entry.address }}</small><small>{{ entry.contactPhone?'公开电话：'+entry.contactPhone:'未提供公开电话' }} · 待核验</small></span><span class="entry-distance"><b>{{ distanceLabel(entry) }}</b><small>驾车距离</small><span>{{ selected?.id===entry.id?'已选择':'选择门店' }}</span></span></button></div>
  <p v-if="!loading&&!distanceLoading&&!pickupPending&&!rows.length">没有匹配的候选网点，请调整搜索内容。</p>
  <nav v-if="total>20" aria-label="深圳候选网点分页"><button type="button" :disabled="busy||loading||page<=1" @click="search(page-1)">上一页</button><span>第 {{ page }} 页 · 共 {{ total }} 家</span><button type="button" :disabled="busy||loading||page*20>=total" @click="search(page+1)">下一页</button></nav>
  <article v-if="selected" class="selection" aria-label="所选门店与派单">
   <div class="selected-summary"><h4>已选门店：{{ cleanName(selected.name) }}</h4><p>{{ chosen?.candidate.address??selected.address }}</p></div>
   <template v-if="choices.length>1&&!showLocationEditor"><p>该门店有多个定位结果，请选择实际地址：</p><label v-for="choice in choices" :key="choice.token" class="location-choice"><input v-model="token" type="radio" :value="choice.token" :disabled="busy||choice.candidate.mock||choice.candidate.status!=='REQUIRES_CONFIRMATION'">{{ choice.candidate.address }}{{ choice.candidate.status==='REQUIRES_CONFIRMATION'?'':'（定位不明确）' }}</label></template>
   <button class="location-edit" type="button" :disabled="busy||disabled" @click="showLocationEditor=!showLocationEditor">{{ showLocationEditor?'收起位置修改':'修改门店位置（可选）' }}</button>
   <section v-if="showLocationEditor" class="location-editor" aria-label="修改门店位置">
    <AmapLocationMap auto-load point-label="维修门店位置" :point="correction??chosen?.candidate.point??choices[0]?.candidate.point" :disabled="busy||disabled" :confirmed="Boolean(chosen)&&!correction" @pick="pick"/>
    <button v-if="correction" class="dispatch-confirm" type="button" :disabled="busy" @click="correct">保存所选门店位置</button>
    <label v-for="choice in choices" :key="choice.token" class="location-choice"><input v-model="token" type="radio" :value="choice.token" :disabled="busy||choice.candidate.mock||choice.candidate.status!=='REQUIRES_CONFIRMATION'">{{ choice.candidate.address }}</label>
   </section>
   <section v-if="blockingReasons.length" class="blocked" aria-label="派单尚缺条件" role="status"><strong>暂不能派单：</strong><ul><li v-for="reason in blockingReasons" :key="reason">{{ reason }}</li></ul><button v-if="!pickupReady||!planId" class="dispatch-confirm" type="button" :disabled="busy||disabled" @click="emit('relocate')">重新定位接车位置</button></section>
   <AccidentDistrictReview v-if="!accidentReady&&order" :order="order" @changed="emit('changed')"/>
   <p class="dispatch-consent">点击“确认派单”即确认门店信息准确、能维修本案车辆并愿意接单。仅为本案登记；门店账号仍需邀请开通。</p>
   <button class="primary dispatch-confirm" type="button" :disabled="!canDispatch" @click="dispatch()">{{ busy?'处理中…':'确认派单' }}</button>
  </article>
  <p v-if="error" role="alert">{{ error }}</p>
 </section>
</template>

<style scoped>
.directory-dispatch{display:grid;gap:15px;padding:18px;border:1px solid #c9dace;background:#f7faf7;border-radius:9px}.directory-dispatch h4{margin:0;font-size:17px}.directory-dispatch p{font-size:13px;line-height:1.8;margin:8px 0}.search,nav{display:flex;gap:12px;align-items:end;justify-content:space-between}.search label{flex:1;display:grid;gap:8px}.directory-dispatch input:not([type=checkbox]):not([type=radio]){width:100%;box-sizing:border-box;padding:10px;border:1px solid #becfc3;border-radius:6px}.directory-dispatch button{font:inherit;padding:10px 14px;border:1px solid #b8ccbd;border-radius:6px;background:white;color:#365b45;cursor:pointer}.directory-dispatch button:disabled{opacity:.5;cursor:not-allowed}.entries{display:grid;gap:8px;max-height:410px;overflow:auto}.entries button{display:flex;justify-content:space-between;text-align:left;gap:16px}.entries button[aria-pressed=true]{border-color:#367657;background:#e8f4eb}.entries small{display:block;font-size:12px;line-height:1.8;color:#63796b}.selection{display:grid;gap:12px;border-top:1px solid #ceddd2;padding-top:18px}.location-choice{display:flex;gap:10px;align-items:start;line-height:1.8;font-size:14px}.directory-dispatch .primary{justify-self:end;background:#365f4b;color:white}.directory-dispatch [role=alert]{color:#a53d34;padding:12px;background:#fff0ec}@media(max-width:650px){.search{align-items:stretch;flex-direction:column}.entries button{flex-direction:column}.directory-dispatch{padding:12px}.primary{width:100%}}
.location-edit{justify-self:start;font-size:12px!important}.dispatch-consent{color:#63796b}.location-editor{display:grid;gap:10px}
</style>
<style scoped>.blocked{padding:14px 16px;background:#fff5e5;border:1px solid #d9b66e;border-radius:7px;color:#755322;font-size:14px;line-height:1.8}.blocked ul{padding-left:22px;margin:8px 0}</style>

<style scoped>
.entries{grid-auto-rows:max-content}.entries>button{height:auto;min-height:100px;align-items:center}.pickup-origin{font-weight:600;color:#2e5548}.distance-progress{color:#365b45;font-size:13px;line-height:1.7}.distance-failure{color:#93613e}.entry-distance{display:grid;gap:5px;flex-shrink:0;text-align:right}.entry-distance b{font-size:17px;color:#2e5548}.entry-distance>span{font-size:13px}@media(max-width:650px){.entry-distance{text-align:left}}
</style>
