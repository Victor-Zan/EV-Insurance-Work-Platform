<script setup lang="ts">
import {computed,inject,nextTick,onMounted,ref,watch} from 'vue'
import {httpClient} from '@/shared/http/client'
import {mapStatus} from './map-recommendation'
import {mapPreviewClientKey} from './map-preview-client'
import DispatchMapCanvas from './DispatchMapCanvas.vue'
import DispatchCandidateList from './DispatchCandidateList.vue'
import AmapLocationMap from './AmapLocationMap.vue'
import PublicWorkshopPanel from './PublicWorkshopPanel.vue'
const props=defineProps<{caseId?:string;selectedShopId?:number;initialAddress?:string;previewOnly?:boolean;parkingSaved?:boolean}>()
const emit=defineEmits<{choose:[value:{shopId:number;queryId:string;name:string}|undefined];pending:[value:boolean];confirmed:[value:{districtId:number;address:string}]}>()
const injectedPreviewClient=inject(mapPreviewClientKey,undefined)
if(props.previewOnly&&!injectedPreviewClient)throw new Error('合成预览必须提供隔离传输，不允许回退真实接口')
const client=props.previewOnly?injectedPreviewClient!:httpClient
interface Region {id:number;name:string;adcode:string}
interface Candidate {token:string;address:string;province:string;city:string;district:string;adcode:string;level:string;status:string;mock:boolean;point:{longitude:number;latitude:number}}
interface ShopRow {shopId:number;name:string;address:string;qualification:string;status:string;metres:number|null;seconds:number|null;calculatedAt:string|null;mock:boolean}
interface Recommendation {queryId:string;provider:string;mock:boolean;scope:string;complete:boolean;expiresAt:string;shops:{page:number;size:number;total:number;records:ShopRow[]}}
interface Exclusion {id:number;name:string;address:string;status:string}
const cities=ref<Region[]>([]),districts=ref<Region[]>([]),city=ref(''),district=ref(''),detail=ref(props.initialAddress??''),candidates=ref<Candidate[]>([]),confirmed=ref<Candidate>(),error=ref(''),busy=ref(false),districtPage=ref(1),districtTotal=ref(0)
const budget=ref<{callsEnabled:boolean;reason:string;providerManaged?:boolean;operations?:{operation:string;total:number;used:number;reserved:number;remaining:number}[]}>()
const operationName:Record<string,string>={GEOCODE:'完整地址解析（兼容接口）',REVERSE:'逆地理核验',DRIVING:'驾车路线',POI_SEARCH:'位置搜索'}
const placePage=ref(1),placeHasMore=ref(false),searchAttempted=ref(false),candidatePreview=ref<Candidate>()
const placeAvailable=computed(()=>!props.previewOnly&&Boolean(budget.value?.callsEnabled&&(budget.value.providerManaged||budget.value.operations?.some(row=>row.operation==='POI_SEARCH'&&row.remaining>0))))
const searchAvailable=computed(()=>props.previewOnly?geocodeAvailable.value:placeAvailable.value)
const searchMaximum=computed(()=>props.previewOnly?200:80)
function operationAvailable(operation:string){if(!budget.value?.callsEnabled)return false;const row=budget.value.operations?.find(item=>item.operation===operation);return !row||row.remaining>0}
const selectedPoint=ref<{longitude:number;latitude:number}>()
const publicMarkers=ref<{id:string;name:string;point:{longitude:number;latitude:number}}[]>([]),publicFocus=ref<{longitude:number;latitude:number}>(),publicInspectedId=ref<string>(),showLegacyRecommendations=ref(false)
watch(()=>confirmed.value?.token,()=>{publicMarkers.value=[];publicFocus.value=undefined;publicInspectedId.value=undefined})
const reverseAvailable=computed(()=>operationAvailable('REVERSE'))
const geocodeAvailable=computed(()=>operationAvailable('GEOCODE')),drivingAvailable=computed(()=>operationAvailable('DRIVING'))
const estimate=ref<{candidates:number;maximumRouteCalls:number;routesRemaining:number|null;fits:boolean}>(),estimateFresh=ref(false)
const resolveReasons=computed(()=>[...(!searchAvailable.value?['位置搜索额度尚未开放或已用完']:[]),...(!city.value?['请选择车辆停放城市']:[]),...(!district.value?['请选择车辆停放区县']:[]),...(detail.value.trim().length<4?['请填写至少4个字符的地址']:[]),...(detail.value.trim().length>searchMaximum.value?[`地址最多${searchMaximum.value}个字符，请修改后再搜索`]:[])])
async function loadBudget(){try{budget.value=(await client.get('/maps/locations/budget')).data.data}catch(e){budget.value={callsEnabled:false,reason:'无法确认地图调用状态，请刷新服务状态'};error.value=e instanceof Error?e.message:'服务状态读取失败'}}
let generation=0
const shopCity=ref(''),recommendation=ref<Recommendation>(),exclusions=ref<Exclusion[]>([]),excludedPage=ref(1),excludedTotal=ref(0)
const context=ref<{accidentRegion:string;vehicleBrand:string;vehicleModel:string}>()
let queryKey='',queryIdentity=''
const previewMarkers=computed(()=>props.previewOnly?(recommendation.value?.shops.records??[]).map((row,index)=>({id:row.shopId,name:row.name,x:22+index*25,y:36+(index%2)*35,selected:props.selectedShopId===row.shopId})):[])
function selectShop(id:number){const query=recommendation.value,row=query?.shops.records.find(item=>item.shopId===id);if(query&&new Date(query.expiresAt).getTime()<=Date.now()){error.value='本次推荐已过期，请明确重新查询；未自动重算';emit('choose',undefined);return}if(!busy.value&&query&&row?.status==='READY')emit('choose',{shopId:id,queryId:query.queryId,name:row.name})}
function pickRealPoint(point:{longitude:number;latitude:number}){if(props.previewOnly||busy.value)return;generation++;selectedPoint.value=point;confirmed.value=undefined;candidates.value=[];candidatePreview.value=undefined;placeHasMore.value=false;searchAttempted.value=false;error.value='';clearRecommendation()}
function previewCandidate(item:Candidate){if(!busy.value)candidatePreview.value=item}
async function verifyPoint(){
 if(props.previewOnly||busy.value||!selectedPoint.value||!district.value||!reverseAvailable.value)return
 busy.value=true;error.value='';const requestGeneration=generation
 try{const choices=(await client.post('/maps/locations/point',{districtId:Number(district.value),...selectedPoint.value},{timeout:15000})).data.data as {token:string;candidate:Candidate}[];if(requestGeneration===generation)candidates.value=choices.map(item=>({...item.candidate,token:item.token}))}
 catch(e){error.value=e instanceof Error?e.message:'选点核验失败；未自动重试'}finally{busy.value=false;await loadBudget()}
}
async function previewPick(point:{x:number;y:number}){if(!props.previewOnly||busy.value)return;if(!city.value||!district.value){error.value='请先选择合成城市和区县，再在模拟网格选点';return}detail.value=`合成测试入口（网格 ${Math.round(point.x)} / ${Math.round(point.y)}）`;await nextTick();await resolve()}

function clearRecommendation(){emit('pending',!confirmed.value);recommendation.value=undefined;estimate.value=undefined;exclusions.value=[];excludedPage.value=1;excludedTotal.value=0;emit('choose',undefined)}
async function regions(kind:'city'|'district'){
  if(busy.value)return
  busy.value=true;error.value='';const requestedCity=city.value
  try{const page=kind==='city'?1:districtPage.value;const response=(await client.get('/maps/locations/regions',{params:{page,size:kind==='city'?100:20,...(kind==='district'?{cityId:Number(city.value)}:{})}})).data.data as {total:number;records:Region[]}
    if(kind==='district'&&requestedCity!==city.value)return
    if(kind==='city'){cities.value=response.records}else{districts.value.push(...response.records);districtTotal.value=response.total;districtPage.value++}
  }catch(e){error.value=e instanceof Error?e.message:'区域加载失败'}finally{busy.value=false}
}
watch(city,async()=>{generation++;district.value='';districts.value=[];districtPage.value=1;districtTotal.value=0;if(city.value)await regions('district')})
watch([city,district,detail],()=>{generation++;confirmed.value=undefined;selectedPoint.value=undefined;candidates.value=[];candidatePreview.value=undefined;placePage.value=1;placeHasMore.value=false;searchAttempted.value=false;error.value='';clearRecommendation()})
watch(shopCity,()=>{generation++;clearRecommendation()})
async function resolve(){
  if(!props.previewOnly){await searchPlaces(1);return}
  if(busy.value||!geocodeAvailable.value||!district.value||detail.value.trim().length<4||detail.value.trim().length>200)return
  searchAttempted.value=false;candidatePreview.value=undefined
  busy.value=true;error.value='';confirmed.value=undefined;selectedPoint.value=undefined;candidates.value=[];clearRecommendation();const requestGeneration=generation
  try{const response=(await client.post('/maps/locations/resolve',{districtId:Number(district.value),detail:detail.value.trim()},{timeout:15000})).data.data as {token:string;candidate:Candidate}[];if(requestGeneration===generation)candidates.value=response.map(item=>({...item.candidate,token:item.token}))}
  catch(e){error.value=e instanceof Error?e.message:'地址解析失败，未自动重试'}finally{busy.value=false;await loadBudget()}
}
async function searchPlaces(page:number){
 if(busy.value||!placeAvailable.value||!district.value||detail.value.trim().length<4||detail.value.trim().length>80||page<1||page>20)return
 busy.value=true;error.value='';confirmed.value=undefined;selectedPoint.value=undefined;candidatePreview.value=undefined;candidates.value=[];placeHasMore.value=false;searchAttempted.value=false;clearRecommendation();const requestGeneration=generation
 try{const result=(await client.post('/maps/locations/places',{districtId:Number(district.value),keywords:detail.value.trim(),page},{timeout:15000})).data.data as {page:number;hasMore:boolean;records:{token:string;candidate:Candidate}[]};if(requestGeneration!==generation)return;candidates.value=result.records.map(item=>({...item.candidate,token:item.token}));placePage.value=result.page;placeHasMore.value=result.hasMore;searchAttempted.value=true}
 catch(e){error.value=e instanceof Error?e.message:'位置搜索失败；未自动切换接口或重试，原输入保留'}finally{busy.value=false;await loadBudget()}
}
async function confirm(item:Candidate){if(busy.value)return;const requestGeneration=generation;busy.value=true;error.value='';try{await client.post(`/maps/locations/${item.token}/confirm`);if(requestGeneration!==generation)return;confirmed.value=item;clearRecommendation();emit('confirmed',{districtId:Number(district.value),address:item.address})}catch(e){error.value=e instanceof Error?e.message:'位置确认失败'}finally{busy.value=false}}
async function excluded(page=1){if(!props.caseId)return;const value=(await client.get(`/maps/cases/${props.caseId}/recommendation-exclusions`,{params:{page,size:20,shopCityId:shopCity.value?Number(shopCity.value):undefined}})).data.data as {total:number;records:Exclusion[]};exclusions.value=value.records;excludedPage.value=page;excludedTotal.value=value.total}
async function query(fresh=false){
  if(busy.value||!drivingAvailable.value||!confirmed.value||!props.caseId)return
  busy.value=true;error.value='';estimate.value=undefined;const requestGeneration=generation
  try{await loadBudget();const value=(await client.get(`/maps/cases/${props.caseId}/recommendation-estimate`,{params:{shopCityId:shopCity.value?Number(shopCity.value):undefined}})).data.data;if(requestGeneration===generation){estimate.value=value;estimateFresh.value=fresh}}
  catch(e){error.value=e instanceof Error?e.message:'候选及预计用量核对失败；未调用高德'}finally{busy.value=false}
}
async function performQuery(){
  if(busy.value||!drivingAvailable.value||!confirmed.value||!props.caseId||!estimate.value?.fits||estimate.value.candidates===0)return
  const fresh=estimateFresh.value,requestGeneration=generation;estimate.value=undefined
  busy.value=true;error.value='';recommendation.value=undefined;emit('choose',undefined)
  const identity=`${confirmed.value.token}:${shopCity.value}`
  if(fresh||identity!==queryIdentity||!queryKey){queryKey=crypto.randomUUID();queryIdentity=identity}
  try{const result=(await client.post(`/maps/cases/${props.caseId}/recommendations`,{locationToken:confirmed.value.token,shopCityId:shopCity.value?Number(shopCity.value):null},{timeout:75000,headers:{'Idempotency-Key':queryKey}})).data.data as Recommendation;if(requestGeneration!==generation)return;recommendation.value=result;const nearest=recommendation.value.shops.records.find(row=>row.status==='READY'&&row.metres!=null);if(nearest&&new Date(result.expiresAt).getTime()>Date.now())emit('choose',{shopId:nearest.shopId,queryId:result.queryId,name:nearest.name});await excluded();await loadBudget()}
  catch(e){error.value=e instanceof Error?e.message:'附近网点查询失败，未自动重试'}finally{busy.value=false;await loadBudget()}
}
async function resultPage(page:number){if(!recommendation.value||busy.value)return;busy.value=true;error.value='';try{recommendation.value=(await client.get(`/maps/recommendations/${recommendation.value.queryId}`,{params:{page,size:20}})).data.data as Recommendation}catch(e){error.value=e instanceof Error?e.message:'分页读取失败'}finally{busy.value=false}}
async function excludedPageChange(page:number){if(busy.value)return;busy.value=true;error.value='';try{await excluded(page)}catch(e){error.value=e instanceof Error?e.message:'资料提示加载失败'}finally{busy.value=false}}
onMounted(async()=>{await loadBudget();await regions('city');if(props.caseId)try{context.value=(await client.get(`/maps/cases/${props.caseId}/recommendation-context`)).data.data}catch(e){error.value=e instanceof Error?e.message:'案件资格上下文加载失败'}})
</script>
<template>
 <section class="parking dispatch-workspace dispatch-location" data-reading="定位与推荐" :aria-busy="busy">
  <article class="dispatch-card location-card">
   <header class="dispatch-card-header"><div><span class="step-label">LOCATION / DISPATCH · 01 确认位置</span><h3>车辆当前停放位置</h3></div><span class="location-state" :class="{ready:confirmed}">{{ confirmed?'已确认':'待核对' }}</span></header>
   <p v-if="previewOnly" class="preview-notice" role="note">Mock交互预览：所有地址、网点与排序数值均为合成资料，不调用高德、不提交正式派单。</p>
   <p class="section-hint">停车位置只用于送店距离；事故服务区县单独核实，不随选点改变。</p>
   <AmapLocationMap v-if="!previewOnly" :point="selectedPoint??confirmed?.point??candidatePreview?.point" :confirmed="Boolean(confirmed)" :disabled="busy" :shops="recommendation?.shops.records" :selected-shop-id="props.selectedShopId" :public-shops="publicMarkers" :public-focus="publicFocus" @inspect="publicInspectedId=$event" @pick="pickRealPoint" @choose="selectShop"/>
   <DispatchMapCanvas v-else :preview="previewOnly" :confirmed="Boolean(confirmed)" :disabled="busy" :markers="previewMarkers" :label="confirmed?'已确认：'+confirmed.address:candidates.length?'待核对：'+(candidates[0]?.address??''):'尚未确认停车位置，请搜索地址或在合成预览中选点'" @pick="previewPick" @choose="selectShop"/>
   <div v-if="selectedPoint&&!previewOnly" class="query-confirmation"><p>暂选坐标（GCJ-02）：{{ selectedPoint.longitude.toFixed(6) }}，{{ selectedPoint.latitude.toFixed(6) }}。尚未确认车辆位置。</p><button type="button" class="primary-action" :disabled="busy||!district||!reverseAvailable" @click="verifyPoint">核验所选位置（最多1次逆地理核验）</button><p v-if="!district">请先选择停车城市和区县。</p><p v-else-if="!reverseAvailable">逆地理核验额度未开放或已用完。</p></div>
 <fieldset class="location-fields" :disabled="busy">
  <div class="region-field"><span class="field-label">城市 / 区县 <small>广东省</small></span><div class="region-selects"><label class="sr-only" for="parking-city">车辆停放城市</label><select id="parking-city" v-model="city" aria-label="车辆停放城市"><option value="">请选择城市</option><option v-for="item in cities" :key="item.id" :value="String(item.id)">{{ item.name }}</option></select><label class="sr-only" for="parking-district">车辆停放区县</label><select id="parking-district" v-model="district" aria-label="车辆停放区县"><option value="">请选择区县</option><option v-for="item in districts" :key="item.id" :value="String(item.id)">{{ item.name }}</option></select></div></div>
  <label class="detail-field">输入地址<input v-model="detail" :maxlength="searchMaximum" aria-label="车辆停放详细地址" placeholder="输入地址"></label>
  <button class="locate-button" type="button" :disabled="busy||!searchAvailable||!district||detail.trim().length<4||detail.trim().length>searchMaximum" @click="resolve">{{ busy?'搜索中…':'搜索位置' }}</button>
 </fieldset>
 <div class="locate-actions"><span class="action-hint">搜索后，请核对候选位置再确认</span><button v-if="districts.length<districtTotal" class="text-button" type="button" :disabled="busy" @click="regions('district')">加载更多区县</button></div>
   <p v-if="!previewOnly" class="section-hint">仅搜索所选广东区县，每页最多10个候选。请核对实际停车位置和道路入口；候选不代表合作网点，查看候选不会额外搜索，确认后才使用该位置。</p>
   <ul v-if="!busy&&resolveReasons.length" class="map-prerequisites" aria-label="地址解析尚缺条件"><li v-for="reason in resolveReasons" :key="reason">{{ reason }}</li></ul>
   <p v-if="!busy&&cities.length===0" class="inline-warning">暂无启用的广东城市资料，请联系管理员维护。</p>
   <ul v-if="candidates.length&&!confirmed" class="location-candidates" aria-label="待核对的地址候选"><li v-for="item in candidates" :key="item.token"><div><strong>{{ item.address }}</strong><small>{{ item.city }} / {{ item.district }} · {{ item.level }}</small></div><button type="button" :disabled="busy" @click="previewCandidate(item)">{{ candidatePreview?.token===item.token?'正在地图查看':'在地图上查看' }}</button><button v-if="item.status==='REQUIRES_CONFIRMATION'" :data-location-token="item.token" type="button" class="primary-action" :disabled="busy" @click="confirm(item)">{{ item.mock?'确认模拟停放位置':'确认停车位置' }}</button><span v-else class="inline-warning">{{ item.status==='REGION_MISMATCH'?'城市或区县不符，不能使用':'定位不够准确，请补充地址' }}</span></li></ul>
   <p v-if="!previewOnly&&searchAttempted&&!candidates.length" role="status" class="inline-warning">本页未找到位置；未自动扩大范围或改用其他接口。请补充地址或在地图上选点。</p>
   <div v-if="!previewOnly&&searchAttempted&&!confirmed" class="candidate-toolbar"><span>地址候选第{{ placePage }}页；翻页将请求新的地点搜索结果。</span><button type="button" :disabled="busy||placePage<=1||!placeAvailable" @click="searchPlaces(placePage-1)">上一页地址</button><button type="button" :disabled="busy||!placeHasMore||!placeAvailable" @click="searchPlaces(placePage+1)">下一页地址</button></div>
   <p v-if="confirmed" class="confirmed-note" role="status">位置已确认；修改地址后需重新核对。仅在本次确认有效期内使用。</p>
  </article>
  <p v-if="error" class="dispatch-error" role="alert">{{ error }}</p>
  <PublicWorkshopPanel v-if="!previewOnly" :case-id="props.caseId" :location-token="confirmed?.token" :parking-ready="props.parkingSaved" :parking-district-id="Number(district)" :inspected-id="publicInspectedId" @choose="emit('choose',$event)" @markers="publicMarkers=$event" @focus="publicFocus=$event" @budget="loadBudget"/>
  <button v-if="!previewOnly" type="button" @click="showLegacyRecommendations=!showLegacyRecommendations">{{ showLegacyRecommendations?'收起原合作网点推荐':'原合作网点推荐（保留既有流程）' }}</button>
  <article v-if="previewOnly||showLegacyRecommendations" class="dispatch-card candidates-card">
   <header class="dispatch-card-header"><div><span class="step-label">02 · 选择网点</span><h3>智能分拨候选</h3></div><button type="button" class="primary-action" :disabled="!drivingAvailable||busy||!confirmed||!props.caseId" @click="query(Boolean(recommendation))">{{ busy?'处理中…':recommendation?'重新查询网点':'查询推荐网点' }}</button></header>
   <div class="candidate-toolbar"><p class="section-hint">先筛选服务资格，再按车辆→网点的道路距离排序，最终由你选择。</p><label>查询范围<select v-model="shopCity" :disabled="busy" aria-label="推荐网点所在城市"><option value="">全部广东合作网点</option><option v-for="item in cities" :key="item.id" :value="String(item.id)">{{ item.name }}</option></select></label></div>
   <p v-if="!busy&&!confirmed" class="inline-warning">请先确认上方停车位置。</p><p v-else-if="!drivingAvailable" class="inline-warning">道路查询额度未开放或已用完，可使用下方人工派单。</p>
   <div v-if="estimate" class="query-confirmation" role="status"><p>符合条件的候选 {{ estimate.candidates }} 家，本次最多计算 {{ estimate.maximumRouteCalls }} 条路线<span v-if="estimate.routesRemaining!=null">（剩余 {{ estimate.routesRemaining }} 次）</span>。</p><p v-if="estimate.candidates===0">暂无合格候选。请核对网点服务区域、车型与位置资料；尚未调用高德路线。</p><p v-else-if="!estimate.fits">候选超出单次上限或剩余额度。请明确缩小查询范围或申请预算；不要修改事故信息。</p><button v-else type="button" class="primary-action" :disabled="busy||!drivingAvailable" @click="performQuery">{{ previewOnly?'确认模拟计算':'确认计算道路距离' }}</button></div>
   <p v-if="recommendation" class="result-caption">{{ previewOnly?'Mock合成排序数值，非真实道路距离':recommendation.mock?'Mock模式，不提供真实道路距离':'高德驾车规划 · 策略32（高德推荐）' }} · {{ recommendation.complete?'本次候选计算完成':'部分距离未知，未完成全部排序' }}<br>范围：{{ recommendation.scope }}</p>
 <template v-if="recommendation&&!previewOnly"><div class="shop-list" aria-label="合作网点候选"><button v-for="(item,index) in recommendation.shops.records" :key="item.shopId" :aria-pressed="props.selectedShopId===item.shopId" :class="{selected:props.selectedShopId===item.shopId}" :disabled="busy||item.status!=='READY'" type="button" @click="selectShop(item.shopId)"><span class="shop-number">{{ (recommendation.shops.page-1)*20+index+1 }}</span><span class="shop-name">{{ item.name }}<small>{{ item.address }}</small><small>{{ item.qualification }} · {{ mapStatus(item.status) }}</small></span><span class="shop-distance">{{ item.metres==null?'距离未知':`${(item.metres/1000).toFixed(2)} km` }}<small>{{ item.seconds==null?'':`约${Math.ceil(item.seconds/60)}分钟` }}</small></span></button></div><p v-if="recommendation.shops.total===0" class="empty">没有符合事故区域、启用、车型及省内位置条件的网点，请先核对事故区县及网点资料。</p><p v-if="recommendation.shops.records.find(item=>item.shopId===props.selectedShopId)" class="selected-label">已选网点：{{ recommendation.shops.records.find(item=>item.shopId===props.selectedShopId)?.name }}</p>
 <div v-if="recommendation.shops.total>20" class="pagination"><button type="button" :disabled="busy||recommendation.shops.page<=1" @click="resultPage(recommendation.shops.page-1)">上一页</button><span>第{{ recommendation.shops.page }}页，共{{ recommendation.shops.total }}个</span><button type="button" :disabled="busy||recommendation.shops.page*20>=recommendation.shops.total" @click="resultPage(recommendation.shops.page+1)">下一页</button></div>
 <details class="result-details"><summary>距离计算与资格详情</summary><p>{{ recommendation.mock?'Mock演示：不提供真实道路距离':'高德地图驾车规划v5 · 策略32（高德推荐）' }} · 车辆→网点。按主方案道路距离排序，不是理论最短距离、实际里程、骑行距离或拖车报价。</p><p>覆盖：{{ recommendation.scope }}。全部候选计算后分页；{{ recommendation.complete?'距离计算完成':'部分或全部距离未知，未完成全体真实距离排序' }}。推荐有效至 {{ new Date(recommendation.expiresAt).toLocaleTimeString() }}。</p><p v-for="item in recommendation.shops.records" :key="item.shopId">{{ item.name }} · {{ mapStatus(item.status) }} · {{ item.calculatedAt?new Date(item.calculatedAt).toLocaleString():'尚无计算时间' }}</p><p>选择只填入原派单控件，仍需点击原派单/改派按钮；提交时重新校验资格。距离未知可人工处理，不会自动派单。</p></details>
</template>

   <DispatchCandidateList v-if="previewOnly" :rows="recommendation?.shops.records??[]" :selected-shop-id="props.selectedShopId" :busy="busy" :preview="previewOnly" :complete="recommendation?.complete" :page="recommendation?.shops.page" :total="recommendation?.shops.total" :expires-at="recommendation?.expiresAt" @choose="selectShop" @page="resultPage"/>
   <p class="submission-hint">03 · 核对所选网点后，点击下方原派单按钮。选择或推荐均不会自动提交。</p>
  </article>
  <details class="map-service-details"><summary>服务状态与高级信息</summary><button type="button" :disabled="busy" @click="loadBudget">刷新地图服务状态（不新增地图调用）</button><p v-if="budget?.callsEnabled===false" role="status">{{ budget.reason }}。不会自动调用高德。</p><p v-if="budget?.providerManaged" role="status">本机不设累计次数上限；高德实际配额未知，供应商权限、额度及限流错误会直接显示，无自动重试。</p><div v-if="!budget?.providerManaged&&budget?.operations?.length" class="map-allowance" role="status"><strong>{{ previewOnly?'合成预览用量（不关联网站真实预算）':'本轮开发测试额度（不是高德账户余额）' }}</strong><p v-for="row in budget.operations" :key="row.operation">{{ operationName[row.operation]??row.operation }}：剩余 {{ row.remaining }} / {{ row.total }} 次，已尝试 {{ row.used }} 次，查询预留 {{ row.reserved }} 次。</p><p>失败、超时计次；刷新和重启不补次数，无自动重试。</p></div><p>省份固定广东省。位置确认最多10分钟，推荐以服务端有效期为准；过期需明确重新查询，提交仍由后端复核。</p><p v-if="context">事故服务区域：{{ context.accidentRegion }} · 车型：{{ context.vehicleBrand }} / {{ context.vehicleModel }}</p><p v-if="recommendation">供应商：{{ recommendation.provider }} · 方向：车辆→网点 · 推荐有效至 {{ new Date(recommendation.expiresAt).toLocaleTimeString() }}。道路规划距离不是理论最短路、实际里程或拖车报价。</p><p>若名称含【测试／非真实合作方】，仅用于隔离联调；学校不是合作维修商，不代表具备维修能力。</p><p>真实底图仅在明确点击加载后请求在线资源；地图点击/拖动不自动核验。选点核验、地址搜索及道路计算均由高德服务处理；受控测试模式仍执行原分类额度，供应商配额模式不设本机累计上限。未使用设备定位，地点搜索不会创建合作网点。</p>
   <details v-if="excludedTotal"><summary>未进入推荐的资料提示（{{ excludedTotal }}个）</summary><p v-for="item in exclusions" :key="item.id">{{ item.name }}：{{ mapStatus(item.status) }}</p><button :disabled="busy||excludedPage<=1" @click="excludedPageChange(excludedPage-1)">上一页</button><button :disabled="busy||excludedPage*20>=excludedTotal" @click="excludedPageChange(excludedPage+1)">下一页</button></details>
   <slot name="manual-fallback" />
  </details>
 </section>
</template>
<style scoped>
.parking{margin:16px 0;display:grid;gap:16px}.dispatch-card{border:1px solid #dce4df;border-radius:11px;background:#fff;overflow:hidden;padding:20px}.dispatch-card-header{display:flex;align-items:center;justify-content:space-between;gap:12px;margin-bottom:14px}.dispatch-card-header h3{margin:4px 0 0;font-size:18px}.step-label{font-size:11px;letter-spacing:1px;color:#7c8b81}.section-hint{font-size:12px;color:#718078;line-height:1.7;margin:0 0 12px}.location-state{font-size:12px;padding:5px 10px;border-radius:20px;background:#f3f3ed;color:#85734e}.location-state.ready{background:#ebf5ee;color:#367451}.location-search{border:0;padding:0;display:flex;align-items:flex-end;gap:10px;flex-wrap:wrap;margin:17px 0 0}.parking label{display:flex;flex-direction:column;gap:6px;font-size:12px;color:#627468}.parking select,.parking input,.parking button{font:inherit;border:1px solid #cdd9d1;border-radius:6px;min-height:37px;padding:7px 10px;box-sizing:border-box;background:white;color:#304c3b}.parking select{max-width:100%}.detail-field{flex:1;min-width:170px}.primary-action{background:#365f4b!important;border-color:#365f4b!important;color:white!important;white-space:nowrap}.primary-action:disabled{background:#e8ede9!important;color:#93a297!important;border-color:#dae2dc!important;cursor:not-allowed}.parking button:focus-visible,.parking input:focus-visible,.parking select:focus-visible{outline:2px solid #477b60;outline-offset:2px}.map-prerequisites{display:flex;gap:6px 18px;flex-wrap:wrap;padding-left:16px;font-size:12px;color:#8a7140;margin:12px 0 0}.location-candidates{list-style:none;padding:0;margin:14px 0 0}.location-candidates li{display:grid;grid-template-columns:minmax(0,1fr) 128px 128px;align-items:center;gap:14px;border:1px solid #d9e5dd;border-radius:7px;padding:13px;margin-top:8px;font-size:13px}.location-candidates li>div{min-width:0;overflow-wrap:anywhere}.location-candidates li>button{width:100%;white-space:nowrap}.location-candidates small{display:block;font-size:11px;margin-top:5px;color:#7a8b80}.confirmed-note{font-size:12px;color:#397451;margin-bottom:0}.candidate-toolbar{display:flex;align-items:center;justify-content:space-between;gap:12px;margin-bottom:16px}.candidate-toolbar .section-hint{margin:0;max-width:65%}.candidate-toolbar select{font-size:12px;max-width:190px}.inline-warning{font-size:12px;color:#8a7140}.query-confirmation{background:#f4f8f5;border:1px solid #dce8df;border-radius:7px;padding:12px 14px;margin-bottom:14px;font-size:13px}.query-confirmation p{margin:0 0 9px;line-height:1.7}.result-caption{font-size:12px;color:#76877b;line-height:1.8}.submission-hint{font-size:12px;color:#6a7b70;margin:17px 0 0;border-top:1px solid #e5ebe7;padding-top:12px}.map-service-details{border:1px solid #e1e8e3;border-radius:8px;padding:13px 16px;font-size:12px;color:#6c7c71}.map-service-details summary{cursor:pointer}.map-service-details p{line-height:1.8}.map-service-details button{margin-top:12px}.dispatch-error{margin:0;padding:12px 15px;border:1px solid #edcfca;border-radius:7px;background:#fff5f2;color:#8c493d;font-size:13px;line-height:1.8}.preview-notice{padding:10px 12px;border-radius:7px;background:#fff7e4;color:#8a6b27;font-size:12px;line-height:1.7}.sr-only{position:absolute;width:1px;height:1px;overflow:hidden;clip:rect(0,0,0,0)}@media(max-width:600px){.dispatch-card{padding:14px}.candidate-toolbar{align-items:flex-start;flex-direction:column}.candidate-toolbar .section-hint{max-width:100%}.location-search label{flex:1;min-width:110px}.location-search .detail-field{flex-basis:100%}.location-search .primary-action{width:100%}.location-candidates li{grid-template-columns:repeat(2,minmax(0,1fr));align-items:center}.location-candidates li>div{grid-column:1/-1}.dispatch-card-header h3{font-size:16px}}

.location-help,.result-details{font-size:12px;line-height:1.7;color:#6a7d72;margin:12px 0}.location-help summary,.result-details summary{cursor:pointer}.location-fields{border:0;margin:0;padding:0;display:grid;grid-template-columns:minmax(200px,1fr) minmax(0,2fr) auto;align-items:end;gap:16px;min-width:0}.location-fields label,.region-field{display:grid;align-content:start;gap:8px;font-size:12px;min-width:0}.field-label small{color:#6a7d72;margin-left:6px}.region-selects{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:8px}.locate-actions,.recommend-actions{display:flex;align-items:center;justify-content:space-between;gap:16px;margin:16px 0}.action-hint{font-size:12px;color:#52665c}.locate-button{background:#345d4d!important;color:white!important;border-color:#345d4d!important}.shop-list{display:grid;grid-template-columns:1fr 1fr;gap:8px;max-height:290px;overflow-y:auto;padding:2px}.shop-list button{display:flex;gap:9px;align-items:center;text-align:left;background:#fff!important;border-color:#d7e2da!important;padding:12px!important;min-width:0}.shop-list button.selected{background:#eff8f0!important;border-color:#44745a!important}.shop-number{font-size:11px;min-width:20px;color:#6b7d74}.shop-name{font-size:12px;line-height:1.5;flex:1;overflow-wrap:anywhere}.shop-name small{display:block;color:#61766a;font-size:10px;margin-top:4px}.shop-distance{font-size:11px;white-space:nowrap;color:#61766a}.shop-distance small{display:block;font-size:10px;margin-top:4px}.selected-label,.confirmed-label{font-size:12px;padding:12px 0 0;color:#2f6145}.empty{font-size:12px;color:#687a70}.text-button{font-size:12px!important}.pagination{display:flex;justify-content:space-between;align-items:center;gap:12px;margin-top:10px;font-size:12px}
@media(max-width:680px){.location-fields,.shop-list{grid-template-columns:1fr}.locate-actions{align-items:flex-start;flex-direction:column}}
.location-fields .detail-field,.location-fields .region-field{margin:0;min-width:0}
.location-fields input,.location-fields select,.location-fields .locate-button{box-sizing:border-box;height:40px;min-height:40px;line-height:normal}
.location-fields input,.location-fields select{width:100%;min-width:0}
.location-fields .locate-button{white-space:nowrap;margin:0}
@media(max-width:680px){.location-fields input,.location-fields select,.location-fields .locate-button{height:44px;min-height:44px}.location-fields .locate-button{width:100%}}
</style>
