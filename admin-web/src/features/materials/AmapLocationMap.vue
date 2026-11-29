<script lang="ts">
// Multiple maps on a dispatch page share the same browser proxy cookie.
let activeMapSessions=0
let sharedBootstrap:Promise<{publicKey:string;servicePath:string;expires:string}>|undefined
let staleSessionCleared=false
</script>
<script setup lang="ts">
import {onMounted,onUnmounted,ref,watch} from 'vue'
import {httpClient} from '@/shared/http/client'
import {loadAmapJs,pointFromEvent,type MapPoint,type AmapNamespace,type JsMap,type JsMarker,type JsBootstrap,type JsEvent} from './amap-js'
const props=defineProps<{pointLabel?:string;point?:MapPoint;confirmed?:boolean;disabled?:boolean;showGuidance?:boolean;autoLoad?:boolean;approximate?:boolean;selectedShopId?:number;shops?:{shopId:number;name:string;status:string;point?:MapPoint;mock?:boolean}[];publicShops?:{id:string;name:string;point:MapPoint}[];publicFocus?:MapPoint}>()
const emit=defineEmits<{pick:[point:MapPoint];choose:[id:number];inspect:[id:string]}>()
const host=ref<HTMLElement>(),state=ref<'idle'|'loading'|'ready'|'failed'>('idle'),error=ref(''),configuration=ref<{enabled:boolean;configured:boolean;reason:string}>()
let mapTimer:ReturnType<typeof setTimeout>|undefined
let api:AmapNamespace|undefined,map:JsMap|undefined,parking:JsMarker|undefined,markers:JsMarker[]=[],disposed=false,issued=false
async function configurationStatus(){try{configuration.value=(await httpClient.get('/maps/js/configuration')).data.data}catch{error.value='无法读取真实地图配置；地址搜索仍可使用'}}
function pick(event:JsEvent){if(props.disabled||disposed)return;const point=pointFromEvent(event);if(point){position(point);emit('pick',point)}}
function position(point:MapPoint){if(!map||!api)return;if(!parking){parking=new api.Marker({position:[point.longitude,point.latitude],draggable:!props.disabled,title:(props.pointLabel??'车辆停车位置')+'（待人工核验）'});parking.on('dragend',()=>{if(parking)pick({lnglat:parking.getPosition()})});map.add(parking)}else parking.setPosition([point.longitude,point.latitude])}
function renderShopMarkers(){if(!map||!api)return;map.remove(markers);markers=[];for(const [index,shop] of (props.shops??[]).entries()){if(!shop.point||shop.mock)continue;const label=document.createElement('button');label.type='button';label.className='amap-shop-marker'+(shop.shopId===props.selectedShopId?' is-selected':'');label.textContent=String(index+1);label.setAttribute('aria-label','选择'+shop.name);label.disabled=Boolean(props.disabled)||shop.status!=='READY';const marker=new api.Marker({position:[shop.point.longitude,shop.point.latitude],content:label,title:shop.name,bubble:false});marker.on('click',()=>{if(!props.disabled&&shop.status==='READY')emit('choose',shop.shopId)});map.add(marker);markers.push(marker)}for(const [index,shop] of (props.publicShops??[]).entries()){const label=document.createElement('button');label.type='button';label.className='amap-shop-marker';label.textContent='修'+(index+1);label.setAttribute('aria-label','核实公开门店'+shop.name);label.disabled=Boolean(props.disabled);const marker=new api.Marker({position:[shop.point.longitude,shop.point.latitude],content:label,title:shop.name+'（维修能力待核实）',bubble:false});marker.on('click',()=>{if(!props.disabled)emit('inspect',shop.id)});map.add(marker);markers.push(marker)}}
function fitDispatchView(){if(props.autoLoad&&parking&&markers.length&&state.value==='ready')map?.setFitView?.([parking,...markers],true,[45,35,35,35],props.approximate?13:15)}
function fail(message:string){clearTimeout(mapTimer);state.value='failed';error.value=message;map?.destroy();map=undefined;parking=undefined;markers=[]}
async function acquireBootstrap():Promise<JsBootstrap>{
 if(!sharedBootstrap){
  sharedBootstrap=(async()=>{
   // A full page reload may leave the preceding HttpOnly grant alive. Revoke
   // that same-browser grant before replacing it; all maps share the replacement.
   if(!staleSessionCleared){await fetch('/_AMapService/session',{method:'DELETE',credentials:'same-origin',keepalive:true});staleSessionCleared=true}
   const value=(await httpClient.post(window.location.origin+'/api/v1/maps/js/bootstrap',{})).data.data as JsBootstrap
   staleSessionCleared=false;return value
  })().catch(e=>{sharedBootstrap=undefined;throw e})
 }
 return sharedBootstrap
}
async function load(){
 if(disposed||state.value==='loading'||state.value==='ready'||!configuration.value?.enabled||!host.value)return
 state.value='loading';error.value=''
 let stage:'bootstrap'|'sdk'|'map'='bootstrap'
 try{if(issued){await revoke();if(disposed)return}const config=await acquireBootstrap();issued=true;activeMapSessions++;if(disposed){void revoke();return}if(config.servicePath!=='/_AMapService')throw new Error('Incompatible map proxy');stage='sdk';api=await loadAmapJs(config);if(disposed)return
  stage='map'
  map=new api.Map(host.value,{viewMode:'2D',zoom:props.point?(props.approximate?13:15):8,center:props.point?[props.point.longitude,props.point.latitude]:[113.5,23.5],resizeEnable:true})
  const current=map
  map.on('click',pick);map.on('complete',()=>{if(!disposed&&map===current){clearTimeout(mapTimer);state.value='ready';fitDispatchView()}});map.on('error',()=>{if(!disposed&&map===current)fail('高德底图未能完成加载；请核对配置与网络，可点击重新加载地图')})
  mapTimer=setTimeout(()=>{if(!disposed&&map===current&&state.value!=='ready')fail('高德底图加载超时；未自动重试，原输入保留，可点击重新加载地图')},15000)
  if(props.point)position(props.point);renderShopMarkers()
 }catch(e){if(!disposed)fail((stage==='bootstrap'?'地图加载配置或会话不可用，请检查前后端版本及登录状态后重新加载；原输入保留。':stage==='sdk'?'高德地图脚本加载失败，请检查网络及JS Key域名限制后重新加载；未自动重试，原输入保留。':'高德地图初始化失败，请重新加载地图；原输入保留。')+(stage==='bootstrap'&&e instanceof Error?'（'+e.message+'）':''))}
}
async function revoke(){if(issued){issued=false;activeMapSessions=Math.max(0,activeMapSessions-1);if(activeMapSessions>0)return;sharedBootstrap=undefined;try{await fetch('/_AMapService/session',{method:'DELETE',credentials:'same-origin',keepalive:true});staleSessionCleared=true}catch{/* No credential or transport details in browser logs. */}}}
watch(()=>props.point,point=>{if(point){position(point);map?.setCenter([point.longitude,point.latitude]);map?.setZoom?.(props.approximate?13:15)}else if(parking){map?.remove(parking);parking=undefined}},{deep:true})
watch(()=>[props.shops,props.selectedShopId,props.disabled,props.publicShops],()=>{parking?.setDraggable(!props.disabled);renderShopMarkers();fitDispatchView()},{deep:true})
watch(()=>props.publicFocus,point=>{if(point)map?.setCenter([point.longitude,point.latitude])},{deep:true})
onMounted(async()=>{await configurationStatus();if(props.autoLoad&&configuration.value?.enabled&&configuration.value.configured&&!disposed)await load()})
onUnmounted(()=>{disposed=true;clearTimeout(mapTimer);map?.destroy();map=undefined;void revoke()})
</script>
<template><section class="amap-location-map" :aria-busy="state==='loading'"><div ref="host" class="amap-host" :aria-label="'高德真实地图，点击暂选'+(pointLabel??'停车位置')"></div><div v-if="state!=='ready'" class="map-loading-cover"><strong>高德地图 · {{ pointLabel??'车辆停放位置' }}</strong><p>{{ configuration?.reason??'正在读取地图配置（不调用高德）…' }}</p><button type="button" :disabled="!configuration?.enabled||disabled||state==='loading'" @click="load">{{ state==='loading'?'正在加载高德地图…':state==='failed'?'重新加载地图':'加载高德地图' }}</button><small>加载后会请求高德在线资源；不自动解析地址或计算路线，不读取设备定位。</small></div><p v-if="error" role="alert">{{ error }}</p><p v-if="showGuidance!==false" class="map-guidance">{{ pointLabel?'点击地图或拖动标记核对'+pointLabel+'。':state==='ready'?(autoLoad?(approximate?'当前标记为路段级粗略位置，距离仅作参考；可补充地址或拖动标记校正。':'已自动定位；点击网点标记可换店，点击地图或拖动接车标记可校正。'):'高德真实底图 · 点击地图或拖动标记只暂选坐标，再点击下方核验按钮。'):'地图尚未加载，可继续使用下方地址搜索。' }}<span v-if="state==='ready'&&!point"> 初始为广东区域概览，不代表所选位置。</span></p></section></template>
<style scoped>.amap-location-map{position:relative}.amap-host{height:330px;border:1px solid #dce4df;border-radius:9px;background:#f2f5f1;overflow:hidden}.map-loading-cover{position:absolute;inset:0 0 auto;height:330px;display:flex;align-items:center;justify-content:center;flex-direction:column;gap:12px;padding:25px;background:linear-gradient(145deg,#edf3ee,#f8faf7);text-align:center;border:1px solid #dce4df;border-radius:9px}.map-loading-cover p{font-size:13px;line-height:1.8;color:#6e7e72;margin:0}.map-loading-cover button{padding:10px 18px;border:1px solid #365f4b;border-radius:6px;background:#365f4b;color:white;cursor:pointer}.map-loading-cover button:disabled{background:#e2e9e2;color:#8a9a89;border-color:#d6dfd5;cursor:not-allowed}.map-loading-cover small{font-size:11px;color:#7b897a;line-height:1.8}.map-guidance{font-size:12px;line-height:1.8;color:#6e7e72;margin:9px 0 0}[role=alert]{color:#a04b3e;font-size:12px;line-height:1.8}@media(max-width:600px){.amap-host,.map-loading-cover{height:280px}}</style>
<style>.amap-shop-marker{border:2px solid #fff;border-radius:50%;background:#718578;color:#fff;width:32px;height:32px;font-weight:bold;box-shadow:0 2px 6px #253b3330;cursor:pointer}.amap-shop-marker.is-selected{background:#2c7657;outline:3px solid #88bca1}</style>
