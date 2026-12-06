const {test}=require('node:test');
const assert=require('node:assert/strict');
const fs=require('node:fs');
const vm=require('node:vm');
const source=fs.readFileSync(require.resolve('../core/cmd/hongguotv/ui/app.js'),'utf8');
function fixture(){
 const nodes={};
 function node(){return {children:[],dataset:{},classList:{toggle(){},add(){},remove(){}},appendChild(n){this.children.push(n)},setAttribute(){},querySelector(){return null},querySelectorAll(){return []},addEventListener(name,fn){this[name]=fn}};}
 const sub={id:'ranklist_prestige',label:'臻果榜',background:[{type:'month',label:'综合',options:[{id:'date_all',label:'总榜'}]},{type:'month',label:'2026年',options:[{id:'date_202611',label:'2026-11 月榜',selected:true},{id:'date_202610',label:'2026-10 月榜'}]}]};
 const c=vm.createContext({rankOptions:[],rankSelection:{rank:'all',rank_sub:sub.id,rank_panel:'',rank_background:''},rankDraftSelection:null,rankFilterOpen:false,
 document:{activeElement:null,getElementById(id){return nodes[id]||(nodes[id]=node())},createElement:node,querySelector(){return null},querySelectorAll(){return []}},uiText:(_,s)=>s,zoneOf:()=>'',goFocus(){},firstVisible:()=>null,loadRank(){c.requests++},requests:0});
 vm.runInContext(source.slice(source.indexOf('  function rankLabel('),source.indexOf('  function updateDetailActions(')),c);
 c.renderRankSelectors([{id:'all',label:'全部',children:[sub]}]);
 return {c,nodes,sub};
}
test('rank history follows the returned default, accepts all-time and resets stale dates',()=>{
 const {c,nodes}=fixture();
 assert.equal(c.rankSelection.rank_background,'date_202611');
 assert.match(c.rankFilterSummary(),/2026-11 月榜/);
 c.rankSelection.rank_panel='cate_11';
 nodes['rank-panels'].children[0].children[1].children[0].click();
 assert.equal(c.rankSelection.rank_background,'date_all');
 assert.equal(c.rankSelection.rank_panel,'');
 assert.equal(c.requests,1);
 assert.equal(c.rankBackgroundSelection({background:[]},'date_all'),null);
 assert.equal(c.rankBackgroundSelection({background:[{options:[{id:'date_202701',selected:true}]}]},'date_202611').id,'date_202701');
});
test('history modal sends the year/month in the background field and keeps the parent rank',()=>{
 const {c,nodes}=fixture();
 c.openRankFilter();
 const button=nodes['rank-filter-options'].children.find(n=>n.dataset.focus==='rank-filter-ranklist_prestige-date_202610');
 assert.ok(button);
 button.click();
 assert.equal(c.rankDraftSelection.rank,'all');
 assert.equal(c.rankDraftSelection.rank_sub,'ranklist_prestige');
 assert.equal(c.rankDraftSelection.rank_background,'date_202610');
 assert.equal(c.rankDraftSelection.rank_panel,'');
});
test('webOS rank adapter preserves independent period selection and official metric',async()=>{
 const provider=fs.readFileSync(require.resolve('../webos/service/provider.js'),'utf8');
 let sent;
 const c=vm.createContext({first:(...v)=>v.find(x=>x!==undefined&&x!==null&&x!=='' )||'',bool:Boolean,number:v=>Number(v)||0,normalize:video=>({series_id:video.series_id,score:video.score}),validID:()=>true,stringArray:()=>[],
 signedJSON:async(path,method,params)=>{sent=params;return {data:{cell_view:{cell_selector:{outer_row:{items:[{selector_item_id:'ranklist_prestige',show_name:'臻果榜',background_selector:{inner_rows:[{type:'month',row_name:'2026年',items:[{selector_item_id:'date_202611',show_name:'11月',outer_text:'2026-11 月榜',is_selected:true}]}]}}]}},cell_data:[{video_data:[{series_id:'9000000000000000001',score:'8.3',rec_text_item:{RecommendText:'9.6分'}}]}]}}}}});
 vm.runInContext(provider.slice(provider.indexOf('  function rankOptions('),provider.indexOf('  function newSeries(')),c);
 const data=await c.rank({rank_background:'date_all',rank_panel:''});
 assert.equal(sent.background_selected_items,'date_all');
 assert.equal(sent.panel_selected_items,'');
 assert.equal(data.ranks[0].background[0].options[0].selected,true);
 assert.equal(data.ranks[0].background[0].options[0].label,'2026-11 月榜');
 assert.equal(data.items[0].score,'9.6');
 assert.equal(data.items[0].heat,'9.6分');
});
