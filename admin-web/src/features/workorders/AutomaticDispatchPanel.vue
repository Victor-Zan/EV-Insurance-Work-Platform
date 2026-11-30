<script setup lang="ts">
import {computed,onMounted,onUnmounted,ref,watch} from 'vue'
import {ElMessageBox} from 'element-plus'
import {httpClient,currentUser} from '@/shared/http/client'
import {ApiError} from '@/shared/http/create-client'
import AmapLocationMap from '../materials/AmapLocationMap.vue'
import AccidentDistrictReview from './AccidentDistrictReview.vue'
import DirectoryDispatchPanel from './DirectoryDispatchPanel.vue'
import {mapStatus} from '../materials/map-recommendation'
import type {WorkOrder} from './work-orders'

const props=defineProps<{caseId:string;order:WorkOrder;simulationDestinations?:boolean}>()
const emit=defineEmits<{changed:[order?:WorkOrder];manual:[]}>()
interface Point {latitude:number;longitude:number}
interface Shop {shopId:number;name:string;address:string;status:string;metres:number|null;seconds:number|null;point?:Point}
interface Recommendation {queryId:string;complete:boolean;expiresAt:string;scope?:string;shops:{page:number;size:number;total:number;records:Shop[]}}
interface Plan {id:string;status:string;message:string;inputAddress:string;source:string;accidentRegion:string;parkingRegion:string;parkingRegionId?:number;location?:{address:string;point:Point};recommendation?:Recommendation;selectedShopId?:number;expiresAt:string;approximate?:boolean;simulation?:boolean}
interface PlaceChoice {token:string;candidate:{address:string;point:Point;status:string;mock:boolean}}
interface Draft {address:string;corrected:boolean;city?:string;districtId?:number;point?:Point;selected?:number;planId?:string;requestKey:string;expires:number}
interface PickupDistrict {id:number;province:string;city:string;name:string}
const base=computed(()=>`/maps/cases/${props.caseId}/automatic-dispatch`)
const storageKey=computed(()=>`dispatch-draft:${currentUser.value?.id}:${props.caseId}:${props.order.version}`)
const initialAddress=()=>props.order.dispatchAddressConfirmed?(props.order.parkingAddress??props.order.accidentAddress??''):(props.order.accidentAddress??'')
const address=ref(initialAddress()),corrected=ref(true),point=ref<Point>(),plan=ref<Plan>(),selected=ref<number>(),selectedShop=ref<Shop>()
const initialDistrict=()=>props.order.dispatchAddressConfirmed?props.order.parkingRegionId??props.order.accidentRegionId:props.order.accidentRegionId
const districtId=ref<number|undefined>(initialDistrict()),city=ref(''),regions=ref<PickupDistrict[]>([]),regionError=ref(''),regionLoading=ref(false)
const cities=computed(()=>[...new Set(regions.value.map(row=>row.city))])
const districts=computed(()=>regions.value.filter(row=>row.city===city.value))
function inferRegion(){
 const matches=regions.value.filter(row=>address.value.includes(row.city)&&address.value.includes(row.name))
 if(matches.length===1){districtId.value=matches[0]!.id;city.value=matches[0]!.city}
}
async function loadRegions(){
 if(regionLoading.value)return
 regionLoading.value=true;regionError.value=''
 try{
  const loaded:PickupDistrict[]=[]
  for(let page=1;page<=50;page++){
   const result=(await httpClient.get('/work-orders/accident-districts',{params:{query:'广东省',page,size:100}})).data.data as {total:number;records:{id:number;name:string}[]}
   if(result.total>5000)throw new Error('区域资料过多，请联系管理员核对')
   for(const row of result.records){const parts=row.name.split('/').map(value=>value.trim());if(parts.length!==3||parts.some(value=>!value))throw new Error('区域资料缺少完整省市区县');loaded.push({id:row.id,province:parts[0]!,city:parts[1]!,name:parts[2]!})}
   if(loaded.length>=result.total){
    if(loaded.length!==result.total||new Set(loaded.map(row=>row.id)).size!==loaded.length)throw new Error('区域资料发生变化，请重新读取')
    if(disposed)return
    regions.value=loaded.filter(row=>row.province==='广东省')
    const current=regions.value.find(row=>row.id===districtId.value)
    if(current)city.value=current.city
    else{districtId.value=undefined;if(!city.value)inferRegion()}
    return
   }
   if(!result.records.length)throw new Error('区域资料未完整加载，请重试')
  }
  throw new Error('区域资料未完整加载，请联系管理员')
 }catch(e){if(!disposed)regionError.value=e instanceof Error?e.message:'接车区域读取失败'}finally{regionLoading.value=false}
}
function stripRegionPrefix(){
 const previous=regions.value.find(row=>row.id===districtId.value)
 if(!previous)return
 let street=address.value.trim()
 for(const part of [previous.province,previous.city,previous.name])while(street.startsWith(part))street=street.slice(part.length).trim()
 address.value=street.replace(/^[·/\s]+/,'')
}
function changeCity(value:string){stripRegionPrefix();city.value=value;districtId.value=undefined;point.value=undefined;editing.value=true;invalidate()}
function changeDistrict(value:string){stripRegionPrefix();districtId.value=value?Number(value):undefined;point.value=undefined;editing.value=true;invalidate();queuePickup()}
const busy=ref(false),submitting=ref(false),editing=ref(false),error=ref(''),now=ref(Date.now()),requestKey=ref<string>(crypto.randomUUID())
const validAddress=computed(()=>address.value.trim().length>=3)
const catalog=ref<{page:number;size:number;total:number;records:Shop[]}>({page:1,size:20,total:0,records:[]})
const visibleShops=computed(()=>plan.value?.recommendation?.shops??catalog.value)
const comparisonUrl=(id:string)=>`/maps/${plan.value?.simulation?'simulation-recommendations':'recommendations'}/${id}`
async function loadCatalog(page=1){if(!props.simulationDestinations)return;try{catalog.value=(await httpClient.get('/maps/simulation-shops',{params:{page,size:20}})).data.data}catch(e){error.value=e instanceof Error?e.message:'模拟网点列表读取失败'}}
function chooseFromMap(id:number){const shop=visibleShops.value.records.find(s=>s.shopId===id);if(shop)choose(shop)}
const expired=computed(()=>Boolean(plan.value&&new Date(plan.value.expiresAt).getTime()<=now.value))
const pickupPending=computed(()=>editing.value&&validAddress.value&&(!city.value||Boolean(districtId.value))&&!error.value&&(!plan.value||plan.value.status==='RUNNING'))
const accidentReady=computed(()=>regions.value.some(row=>row.id===props.order.accidentRegionId)&&(!plan.value?.location||Boolean(plan.value.accidentRegion)))
const places=ref<{page:number;hasMore:boolean;records:PlaceChoice[]}>(),placeBusy=ref(false),placeError=ref('')
const canSearchPlaces=computed(()=>!busy.value&&!submitting.value&&!expired.value&&plan.value?.status==='NEEDS_REVIEW'&&!plan.value.location&&Boolean(plan.value.parkingRegionId)&&validAddress.value&&address.value.trim().length<=80)
function clearPlaces(){places.value=undefined;placeError.value='';placeBusy.value=false}
async function searchPlaces(page=1){
 if(!canSearchPlaces.value||placeBusy.value||page<1||page>20)return
 const requestGeneration=generation;placeBusy.value=true;placeError.value='';places.value=undefined
 try{const result=(await httpClient.post('/maps/locations/places',{districtId:plan.value!.parkingRegionId,keywords:address.value.trim(),page},{timeout:15000})).data.data;if(!disposed&&requestGeneration===generation)places.value=result}
 catch(e){if(!disposed&&requestGeneration===generation)placeError.value=e instanceof Error?e.message:'地标搜索失败，输入已保留；请明确重试'}
 finally{if(requestGeneration===generation)placeBusy.value=false}
}
async function choosePlace(choice:PlaceChoice){
 if(!canSearchPlaces.value||placeBusy.value||!places.value?.records.includes(choice)||choice.candidate.mock||choice.candidate.status!=='REQUIRES_CONFIRMATION')return
 pickPoint(choice.candidate.point);await prepare(true)
}
const canDispatch=computed(()=>!busy.value&&!submitting.value&&!expired.value&&Boolean(plan.value?.location)&&Boolean(selected.value)&&selectedShop.value?.status==='READY'&&selectedShop.value.metres!=null&&Boolean(plan.value&&['READY','PARTIAL','APPROXIMATE'].includes(plan.value.status)))
let composing=false,generation=0,lastSubmitted='',restoredPlanId:string|undefined,disposed=false,pollTimer:ReturnType<typeof setTimeout>|undefined,clockTimer:ReturnType<typeof setInterval>|undefined,pickupTimer:ReturnType<typeof setTimeout>|undefined
function persist(){
 const draft:Draft={address:address.value,corrected:corrected.value,city:city.value,districtId:districtId.value,point:point.value,selected:selected.value,planId:plan.value?.id,requestKey:requestKey.value,expires:Date.now()+600000}
 try{sessionStorage.setItem(storageKey.value,JSON.stringify(draft))}catch{/* Server deduplication remains authoritative when browser storage is unavailable. */}
}
function restore(){
  try{const value=JSON.parse(sessionStorage.getItem(storageKey.value)??'null') as Draft|null;if(value&&value.expires>Date.now()){address.value=value.address;corrected.value=true;city.value=value.city??'';districtId.value=value.city!==undefined?value.districtId:(value.address.trim()===initialAddress().trim()?initialDistrict():undefined);point.value=value.point;selected.value=value.corrected?value.selected:undefined;restoredPlanId=value.corrected?value.planId:undefined;requestKey.value=value.corrected?value.requestKey:crypto.randomUUID()}}catch{/* Ignore an unavailable or malformed local draft. */}
}
function invalidate(){clearTimeout(pickupTimer);generation++;clearPlaces();clearTimeout(pollTimer);busy.value=false;lastSubmitted='';restoredPlanId=undefined;plan.value=undefined;selected.value=undefined;selectedShop.value=undefined;error.value='';persist()}
function changeAddress(value:string){editing.value=true;corrected.value=true;address.value=value;inferRegion();point.value=undefined;invalidate();queuePickup()}
function pickPoint(value:Point){editing.value=true;corrected.value=true;point.value=value;invalidate();queuePickup()}
function startComposition(){composing=true;clearTimeout(pickupTimer)}
function finishComposition(value:string){composing=false;changeAddress(value)}
function queuePickup(){
 clearTimeout(pickupTimer)
 if(composing||submitting.value||!validAddress.value||city.value&&!districtId.value)return
 pickupTimer=setTimeout(()=>void prepare(true),900)
}
function choose(shop:Shop){if(busy.value||expired.value||shop.status!=='READY'||shop.metres==null)return;selected.value=shop.shopId;selectedShop.value=shop;persist()}
async function apply(value:Plan,requestGeneration:number){
 if(disposed||requestGeneration!==generation)return
 if(restoredPlanId&&restoredPlanId!==value.id){selected.value=undefined;selectedShop.value=undefined}
 restoredPlanId=value.id
 plan.value=value;error.value=''
 const rows=value.recommendation?.shops.records??[]
 // A restored manual choice is kept only while it still belongs to this same valid plan.
 if(selected.value&&!rows.some(s=>s.shopId===selected.value)&&value.recommendation){
  for(let page=2;page<=Math.ceil(value.recommendation.shops.total/20)&&page<=3;page++){
   const next=(await httpClient.get(`/maps/${value.simulation?'simulation-recommendations':'recommendations'}/${value.recommendation.queryId}`,{params:{page,size:20}})).data.data as Recommendation
   if(disposed||requestGeneration!==generation)return
   const chosen=next.shops.records.find(s=>s.shopId===selected.value);if(chosen){selectedShop.value=chosen;break}
  }
 }
 if(!selected.value)selected.value=value.selectedShopId??undefined
 selectedShop.value=rows.find(s=>s.shopId===selected.value)??selectedShop.value
 if(selectedShop.value&&(selectedShop.value.status!=='READY'||selectedShop.value.metres==null)){selected.value=undefined;selectedShop.value=undefined}
 if(!['READY','PARTIAL','APPROXIMATE'].includes(value.status)){selected.value=undefined;selectedShop.value=undefined}
 persist()
 if(value.status==='RUNNING')pollTimer=setTimeout(()=>void poll(value.id,requestGeneration),900)
}
async function poll(id:string,requestGeneration:number){
 try{const value=(await httpClient.get(`${base.value}/${id}`)).data.data as Plan;await apply(value,requestGeneration)}
 catch(e){if(!disposed&&requestGeneration===generation){error.value=e instanceof Error?e.message:'任务读取失败，请明确重试';busy.value=false}}
 finally{if(requestGeneration===generation&&plan.value?.status!=='RUNNING')busy.value=false}
}
async function prepare(retry=false){
 clearTimeout(pickupTimer)
 if(composing||busy.value||submitting.value||!validAddress.value)return
 if(city.value&&!districtId.value){error.value='请选择接车区县';return}
 const identity=JSON.stringify([props.order.version,address.value.trim(),corrected.value,districtId.value,point.value])
 if(!retry&&lastSubmitted===identity)return
 lastSubmitted=identity;const requestGeneration=++generation;clearPlaces();clearTimeout(pollTimer)
 const priorPlanId=plan.value?.id
 if(retry){requestKey.value=crypto.randomUUID();selected.value=undefined;selectedShop.value=undefined}
 busy.value=true;error.value='';persist()
 try{
  const value=(await httpClient.post(base.value,{address:address.value.trim(),corrected:corrected.value,districtId:districtId.value,point:point.value??null,retry,requestKey:requestKey.value},{timeout:85000})).data.data as Plan
  if(disposed||requestGeneration!==generation)return
  if(priorPlanId&&priorPlanId!==value.id){selected.value=undefined;selectedShop.value=undefined}
  await apply(value,requestGeneration)
 }catch(e){if(!disposed&&requestGeneration===generation){error.value=e instanceof Error?e.message:'定位或推荐失败，输入已保留；未自动重试';plan.value=undefined}}
 finally{if(!disposed&&requestGeneration===generation&&plan.value?.status!=='RUNNING')busy.value=false}
}
async function resultPage(page:number){
 if(!plan.value?.recommendation){await loadCatalog(page);return}
 if(busy.value)return
 const requestGeneration=generation;busy.value=true
 try{const result=(await httpClient.get(comparisonUrl(plan.value.recommendation.queryId),{params:{page,size:20}})).data.data as Recommendation;if(requestGeneration===generation&&plan.value)plan.value.recommendation=result}
 catch(e){error.value=e instanceof Error?e.message:'网点分页读取失败'}finally{if(requestGeneration===generation)busy.value=false}
}
async function dispatch(confirmPossibleDuplicate=false,duplicateReason:string|null=null){
 if(!canDispatch.value||!plan.value)return
 submitting.value=true;error.value=''
 try{
  const response=await httpClient.post(`${base.value}/${plan.value.id}/dispatch`,{shopId:selected.value,confirmPossibleDuplicate,duplicateReason},{headers:{'Idempotency-Key':`automatic-dispatch-${plan.value.id}`}})
  try{sessionStorage.removeItem(storageKey.value)}catch{/* Dispatch success does not depend on browser storage. */}
  emit('changed',response.data.data as WorkOrder)
 }catch(e){
  if(e instanceof ApiError&&e.code==='POSSIBLE_DUPLICATE'&&!confirmPossibleDuplicate){
   try{const result=await ElMessageBox.prompt('该车主在此网点存在短期案件，请填写继续派单原因','疑似重复案件',{inputValidator:value=>Boolean(value.trim())||'原因必填'});submitting.value=false;await dispatch(true,result.value.trim())}catch{/* The user kept the plan without dispatching. */}
  }else error.value=e instanceof Error?e.message:'派单结果未确认，请刷新案件核对后重试'
 }finally{submitting.value=false}
}
watch(()=>props.order.version,()=>{clearTimeout(pickupTimer);generation++;clearPlaces();clearTimeout(pollTimer);busy.value=false;plan.value=undefined;selected.value=undefined;selectedShop.value=undefined;lastSubmitted='';requestKey.value=crypto.randomUUID();if(!editing.value){address.value=initialAddress();const initial=regions.value.find(row=>row.id===initialDistrict());districtId.value=initial?.id;city.value=initial?.city??'';if(!initial)inferRegion()}restore();if(!editing.value&&validAddress.value)void prepare()})
onMounted(async()=>{restore();void loadCatalog();editing.value=!address.value;clockTimer=setInterval(()=>{now.value=Date.now()},1000);await loadRegions();if(!disposed&&validAddress.value){if(editing.value)queuePickup();else void prepare()}})
onUnmounted(()=>{disposed=true;generation++;clearTimeout(pollTimer);clearInterval(clockTimer);clearTimeout(pickupTimer)})
</script>

<template>
 <section class="automatic-dispatch" aria-label="自动定位与网点推荐" :aria-busy="busy||submitting">
  <header><div><span class="eyebrow">接车与派单</span><h3>接车地点</h3></div><span class="status" role="status">{{ busy?'定位与道路比较中…':expired?'推荐已过期':plan?.approximate?'粗略定位':plan?.location?'已定位':'待定位' }}</span></header>
  <section class="pickup-editor" aria-label="编辑接车地点">
   <AmapLocationMap auto-load point-label="接车地点" :show-guidance="false" :point="point??plan?.location?.point" :approximate="plan?.approximate" :confirmed="Boolean(plan?.location)&&!plan?.approximate" :disabled="submitting" :shops="visibleShops.records" :selected-shop-id="selected" @pick="pickPoint" @choose="chooseFromMap"/>
   <form class="pickup-fields" @submit.prevent="prepare(true)">
    <label>城市<select :value="city" :disabled="submitting||regionLoading" aria-label="接车城市" @change="changeCity(($event.target as HTMLSelectElement).value)"><option value="">请选择城市</option><option v-for="item in cities" :key="item" :value="item">{{ item }}</option></select></label>
    <label>区县<select :value="districtId??''" :disabled="submitting||regionLoading||!city" aria-label="接车区县" @change="changeDistrict(($event.target as HTMLSelectElement).value)"><option value="">请选择区县</option><option v-for="item in districts" :key="item.id" :value="item.id">{{ item.name }}</option></select></label>
    <label class="pickup-address" for="automatic-pickup">接车地址<input id="automatic-pickup" :value="address" :disabled="submitting" maxlength="200" placeholder="输入接车道路、门牌或地标" @input="changeAddress(($event.target as HTMLInputElement).value)" @compositionstart="startComposition" @compositionend="finishComposition(($event.target as HTMLInputElement).value)"></label>
    <button class="dispatch-confirm" type="submit" :disabled="busy||submitting||!validAddress">{{ busy?'正在定位…':'搜索位置' }}</button>
   </form>
   <p v-if="regionError" class="failure" role="alert">{{ regionError }} <button type="button" @click="loadRegions">重试读取区域</button></p>
   <button v-if="point" class="dispatch-confirm map-point-action" type="button" :disabled="busy||submitting" @click="prepare(true)">使用所选接车点重新推荐</button>
  </section>
  <p v-if="plan?.location&&!expired" class="notice ready" role="status">{{ plan.approximate?'路段估算位置':'已核验接车位置' }}：{{ plan.location.address }}</p>
  <p v-if="!simulationDestinations&&!plan?.location&&plan?.message" class="notice" role="status">接车位置尚未就绪：{{ plan.message }}</p>
  <section v-if="plan?.status==='NEEDS_REVIEW'&&!plan.location&&plan.parkingRegionId&&!expired" class="landmark-search" aria-label="地标候选核对">
   <p>大厦、园区等简称可能对应多个地点。可在{{ plan.parkingRegion }}搜索候选，核对具体建筑与入口后选择。</p>
   <button class="dispatch-confirm" type="button" :disabled="!canSearchPlaces||placeBusy" @click="searchPlaces()">{{ placeBusy?'正在搜索地标…':'搜索地标候选' }}</button>
   <p v-if="address.trim().length>80">地标搜索最多80字，请缩短地址后重新定位。</p>
   <p v-if="placeError" class="failure" role="alert">{{ placeError }}</p>
   <p v-if="places&&!places.records.length" role="status">没有找到候选，请补充道路、建筑全名或在地图上选择接车点。</p>
   <ul v-if="places?.records.length"><li v-for="choice in places.records" :key="choice.token"><span>{{ choice.candidate.address }}<small v-if="choice.candidate.status!=='REQUIRES_CONFIRMATION'||choice.candidate.mock">{{ choice.candidate.mock?'模拟位置不可采用':choice.candidate.status==='REGION_MISMATCH'?'候选地点与接车区县不一致':'位置不够明确，请补充地址' }}</small></span><button class="dispatch-confirm" type="button" :disabled="!canSearchPlaces||placeBusy||choice.candidate.mock||choice.candidate.status!=='REQUIRES_CONFIRMATION'" @click="choosePlace(choice)">选择此处并核验</button></li></ul>
   <nav v-if="places&&(places.page>1||places.hasMore)" aria-label="地标候选分页"><button type="button" :disabled="!canSearchPlaces||placeBusy||places.page<=1" @click="searchPlaces(places.page-1)">上一页</button><span>第{{ places.page }}页</span><button type="button" :disabled="!canSearchPlaces||placeBusy||!places.hasMore" @click="searchPlaces(places.page+1)">下一页</button></nav>
  </section>
  <p v-if="error" class="failure" role="alert">{{ error }}</p>
  <button class="dispatch-confirm" v-if="!simulationDestinations&&(error||expired||!plan?.location&&plan?.status==='NEEDS_REVIEW')" type="button" :disabled="busy||submitting||!validAddress" @click="prepare(true)">重新定位接车位置</button>
  <AccidentDistrictReview v-if="simulationDestinations&&plan?.location&&!accidentReady" :order="order" required @changed="emit('changed')"/>
  <DirectoryDispatchPanel v-if="!simulationDestinations" :case-id="caseId" :order="order" :plan-id="plan?.id" :pickup-pending="pickupPending" :pickup-address="plan?.location?.address||address" :pickup-ready="Boolean(plan?.location)&&!expired&&!busy" :accident-ready="accidentReady" :disabled="busy||submitting" @changed="emit('changed',$event)" @relocate="prepare(true)"/>
  <details :open="simulationDestinations"><summary>已合作网点道路推荐（可选）</summary>
  <section class="shop-catalog" aria-label="已导入网点与接车地点距离"><header><h4>{{ simulationDestinations?'已导入模拟维修网点':'本次合作维修网点' }}</h4><small>{{ visibleShops.total }} 家 · {{ plan?.approximate?'按粗略位置估算':'驾车道路距离' }}</small></header><p v-if="!visibleShops.records.length" class="comparison-scope">{{ busy?'正在计算网点距离…':'尚无可展示网点，请核对服务配置或点击重新计算。' }}</p><div class="shop-choices"><button v-for="(shop,index) in visibleShops.records" :key="shop.shopId" type="button" :disabled="busy||submitting||expired||shop.status!=='READY'||shop.metres==null" :aria-pressed="selected===shop.shopId" @click="choose(shop)"><span><strong>{{ (visibleShops.page-1)*visibleShops.size+index+1 }}. {{ shop.name }}</strong><small>{{ shop.address }}</small><small>{{ selected===shop.shopId?'已选择 · ':'' }}{{ mapStatus(shop.status) }}</small></span><b>{{ shop.metres==null?(shop.status==='NOT_CALCULATED'?'待计算':'距离未知'):(shop.metres/1000).toFixed(2)+' km' }}</b></button><nav v-if="visibleShops.total>visibleShops.size" aria-label="候选网点分页"><button :disabled="busy||visibleShops.page<=1" @click="resultPage(visibleShops.page-1)">上一页</button><span>第{{ visibleShops.page }}页 · 共{{ visibleShops.total }}家</span><button :disabled="busy||visibleShops.page*visibleShops.size>=visibleShops.total" @click="resultPage(visibleShops.page+1)">下一页</button></nav></div></section>
  <p v-if="plan?.message&&!busy" class="notice" :class="{ready:plan.status==='READY'}" role="status">{{ plan.message }}</p>
  <p v-if="busy" class="notice" role="status">正在复核省市区、定位精度和网点资格，再按接车位置到网点的驾车道路距离比较。请稍候。</p>
  <article v-if="selectedShop" class="recommended"><span class="eyebrow">{{ selected!==plan?.selectedShopId?'当前手动选择':plan?.approximate?'按粗略位置推荐':plan?.status==='READY'?'道路距离最近的网点':'人工核对选择' }}</span><div><h4>{{ selectedShop.name }}</h4><strong>{{ selectedShop.metres==null?'距离未知':(selectedShop.metres/1000).toFixed(2)+' km' }}</strong></div><p>{{ selectedShop.address }}</p><small>驾车道路距离 · 接车位置 → 网点</small></article>
  <p v-if="plan?.recommendation" class="comparison-scope">比较范围：{{ plan.recommendation.scope||'事故区县服务资格内的广东合作网点' }}。本次进入道路计算 {{ plan.recommendation.shops.total }} 家；资料缺失与计算失败时不会认定全体最近。</p>
  <div class="final-action"><button v-if="error||expired||plan&&['NEEDS_REVIEW','PARTIAL','EXPIRED'].includes(plan.status)" type="button" :disabled="busy||submitting||!validAddress" @click="prepare(true)">重新定位并计算</button><button class="primary dispatch-confirm" type="button" :disabled="!canDispatch" @click="dispatch()">{{ submitting?'正在派单…':'核对位置和网点并派单' }}</button></div>

  </details>
  <footer><p>最终确认才保存必要位置并派单。推荐失效后需明确重算；系统不会自动派单或自动改派。</p><button type="button" :disabled="busy||submitting" @click="emit('manual')">异常处理／使用人工派单</button></footer>
 </section>
</template>

<style scoped>
.automatic-dispatch{display:grid;gap:20px;padding:24px;border:1px solid #dce4df;border-radius:11px;background:#fff;color:#304c3b}.automatic-dispatch header,.recommended>div,.final-action,.facts>div,footer{display:flex;align-items:center;justify-content:space-between;gap:16px}.automatic-dispatch h3{font-size:20px;margin:5px 0 0}.eyebrow,.status{font-size:12px;color:#697d70}.status{padding:7px 10px;background:#f1f5f2;border-radius:20px}.facts{margin:0;display:grid;gap:20px}.facts>div{align-items:flex-start}.facts dt{width:64px;flex-shrink:0;color:#748479;font-size:13px}.facts dd{flex:1;margin:0;line-height:1.7;font-size:14px;overflow-wrap:anywhere}.facts small,.shop-choices small{display:block;color:#748479;font-size:12px}.automatic-dispatch button,.automatic-dispatch input,.automatic-dispatch select{font:inherit;border:1px solid #cad7ce;border-radius:6px;background:#fff;color:#365b45;padding:9px 12px;box-sizing:border-box}.automatic-dispatch button{cursor:pointer;font-size:13px;min-height:38px}.automatic-dispatch button:disabled{opacity:.5;cursor:not-allowed}.automatic-dispatch button:focus-visible,.automatic-dispatch input:focus-visible,.automatic-dispatch select:focus-visible{outline:2px solid #477b60;outline-offset:2px}.automatic-dispatch .primary{background:#365f4b;color:#fff;border-color:#365f4b;padding:12px 22px;margin-left:auto}.correction{padding:16px;background:#f6f8f6;border-radius:7px}.correction label{display:grid;gap:9px;font-size:13px}.correction input{width:100%}.correction p,footer p,.map-correction p{font-size:12px;color:#748479;line-height:1.8;margin-bottom:0}.notice,.failure{padding:12px 15px;margin:0;border-radius:6px;background:#fbf7ec;color:#826839;font-size:13px;line-height:1.8}.notice.ready{background:#eef6ef;color:#3b6a49}.failure{background:#fff2ef;color:#944d40}.recommended{padding:20px;background:#f3f7f3;border:1px solid #d8e5d9;border-radius:8px}.recommended h4{font-size:18px;margin:12px 0}.recommended strong{font-size:22px;white-space:nowrap}.recommended p,.recommended small{font-size:12px;color:#6f8375;margin:0 0 6px}.shop-choices{display:grid;gap:8px}.shop-choices>button{display:flex;text-align:left;align-items:center;justify-content:space-between;gap:16px}.shop-choices [aria-pressed=true]{border-color:#477b60;background:#eff6ef}.shop-choices b{white-space:nowrap}.shop-choices nav{display:flex;justify-content:space-between;align-items:center;font-size:12px}.map-correction{font-size:13px;border-top:1px solid #e4eae5;padding-top:18px}.map-correction summary{cursor:pointer;margin-bottom:12px}footer{align-items:flex-start;border-top:1px solid #e4eae5;padding-top:14px}footer p{margin:0;max-width:60%}@media(max-width:700px){.automatic-dispatch{padding:16px}.facts>div{flex-wrap:wrap}.facts dd{min-width:60%}.facts button{margin-left:80px}.automatic-dispatch header,footer{align-items:flex-start;flex-direction:column}footer p{max-width:none}.final-action{flex-wrap:wrap}.automatic-dispatch .primary{width:100%}}
@media(max-width:700px){.recommended>div{display:block}.recommended strong{display:block;margin:6px 0 12px}.recommended h4{font-size:16px;line-height:1.6}.shop-choices>button{align-items:flex-start;flex-direction:column;gap:8px}}
.comparison-scope{font-size:12px;line-height:1.8;color:#748479;margin:0}.map-correction h4,.shop-catalog h4{font-size:15px;margin:0 0 12px}.shop-catalog header{margin-bottom:10px}.shop-catalog header small{font-size:12px;color:#748479}.precision-label{font-size:12px;color:#936927;font-weight:400;margin-left:8px}
</style>
<style scoped>
.landmark-search{padding:16px;border:1px solid #dce4df;border-radius:8px}.landmark-search p{font-size:13px;line-height:1.7}.landmark-search ul{list-style:none;padding:0;margin:12px 0}.landmark-search li{display:flex;align-items:center;justify-content:space-between;gap:16px;padding:12px 0;border-bottom:1px solid #e4ebe6;font-size:13px;line-height:1.6}.landmark-search li span{min-width:0;overflow-wrap:anywhere}.landmark-search li button{flex-shrink:0}.landmark-search small{display:block;color:#8a6244}.landmark-search nav{display:flex;align-items:center;justify-content:space-between;gap:12px;font-size:13px}@media(max-width:600px){.landmark-search li{align-items:flex-start;flex-direction:column}}
</style>

<style scoped>
.pickup-fact{padding:16px;background:#edf4ef;border:1px solid #c9dcd0;border-radius:8px}.pickup-fact dd strong{font-size:17px;color:#294d3f}.accident-fact{padding:0 16px}.accident-fact dd{font-size:13px;color:#708074}@media(max-width:700px){.pickup-fact button{margin-left:0;width:100%}.pickup-fact dd strong{font-size:15px}.accident-fact{padding:0}}
</style>

<style scoped>
.pickup-editor{display:grid;gap:16px;min-width:0}.pickup-fields{display:grid;grid-template-columns:minmax(120px,1fr) minmax(120px,1fr) minmax(220px,4fr) auto;gap:16px;align-items:end}.pickup-fields label{display:grid;margin:0;gap:8px;min-width:0;font-size:13px;color:#60796c}.pickup-fields input,.pickup-fields select,.pickup-fields>button{width:100%;height:42px;min-width:0}.pickup-fields>button{white-space:nowrap}.map-point-action{justify-self:start}@media(max-width:1000px){.pickup-fields{grid-template-columns:1fr 1fr}.pickup-address{grid-column:1/-1}.pickup-fields>button{grid-column:1/-1}}@media(max-width:400px){.pickup-fields{gap:12px}.pickup-fields select{padding:9px 6px}}
</style>
