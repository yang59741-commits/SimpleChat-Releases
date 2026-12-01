'use strict';
/* ============================================================
 * 角色酒馆 demo · 共享数据（三版界面共用同一份数据与交互逻辑）
 * ============================================================ */

const WOLF = 'assets/wolf.webp';

/* ---------- 图标（lucide 风格，24 栅格描边） ---------- */
const ICONS = {
  back: '<path d="M15 18l-6-6 6-6"/>',
  fwd: '<path d="M9 18l6-6-6-6"/>',
  down: '<path d="M6 9l6 6 6-6"/>',
  more: '<circle cx="5" cy="12" r="1.2"/><circle cx="12" cy="12" r="1.2"/><circle cx="19" cy="12" r="1.2"/>',
  plus: '<path d="M12 5v14M5 12h14"/>',
  up: '<path d="M12 19V5M5 12l7-7 7 7"/>',
  stop: '<rect x="7" y="7" width="10" height="10" rx="2" fill="currentColor" stroke="none"/>',
  search: '<circle cx="11" cy="11" r="7"/><path d="M20 20l-3.6-3.6"/>',
  compass: '<circle cx="12" cy="12" r="9.5"/><path d="M15.8 8.2l-2 5.6-5.6 2 2-5.6z"/>',
  chat: '<path d="M20.5 12a8.5 8.5 0 0 1-12.3 7.6L3.5 20.5l1-4.4A8.5 8.5 0 1 1 20.5 12z"/>',
  pen: '<path d="M12 20h9"/><path d="M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4z"/>',
  user: '<circle cx="12" cy="8" r="4"/><path d="M4 21a8 8 0 0 1 16 0"/>',
  users: '<circle cx="9" cy="8" r="3.6"/><path d="M2 20.5a7 7 0 0 1 14 0"/><path d="M16 4.3a3.6 3.6 0 0 1 0 7.2M22 20.5a7 7 0 0 0-4.5-6.5"/>',
  book: '<path d="M4 19.5A2.5 2.5 0 0 1 6.5 17H20V3H6.5A2.5 2.5 0 0 0 4 5.5z"/><path d="M4 19.5A2.5 2.5 0 0 0 6.5 22H20v-5"/>',
  sliders: '<path d="M4 21v-7M4 10V3M12 21v-9M12 8V3M20 21v-5M20 12V3M1 14h6M9 8h6M17 16h6"/>',
  bulb: '<path d="M9 18h6M10 22h4"/><path d="M12 2a7 7 0 0 0-4 12.7c.6.5 1 1.3 1 2.3h6c0-1 .4-1.8 1-2.3A7 7 0 0 0 12 2z"/>',
  branch: '<circle cx="6" cy="5" r="2.2"/><circle cx="6" cy="19" r="2.2"/><circle cx="18" cy="7" r="2.2"/><path d="M6 7.2v9.6M18 9.2c0 4.8-5 5-10.5 8.2"/>',
  mic: '<rect x="9" y="2.5" width="6" height="12" rx="3"/><path d="M5 11a7 7 0 0 0 14 0M12 18v3.5"/>',
  image: '<rect x="3" y="3" width="18" height="18" rx="3"/><circle cx="9" cy="9" r="2"/><path d="M21 15l-5-5L5 21"/>',
  phone: '<path d="M22 16.9v3a2 2 0 0 1-2.2 2 19.8 19.8 0 0 1-8.6-3.1 19.5 19.5 0 0 1-6-6A19.8 19.8 0 0 1 2.1 4.2 2 2 0 0 1 4.1 2h3a2 2 0 0 1 2 1.7c.1.9.4 1.8.7 2.7a2 2 0 0 1-.5 2.1L8 9.8a16 16 0 0 0 6 6l1.3-1.3a2 2 0 0 1 2.1-.4c.9.3 1.8.6 2.7.7a2 2 0 0 1 1.7 2z"/>',
  refresh: '<path d="M20.5 12a8.5 8.5 0 1 1-2.5-6L20.5 8.5"/><path d="M20.5 3.5v5h-5"/>',
  copy: '<rect x="9" y="9" width="12" height="12" rx="2"/><path d="M5 15V5a2 2 0 0 1 2-2h10"/>',
  trash: '<path d="M3 6h18M8 6V4h8v2M6 6l1 14h10l1-14"/>',
  x: '<path d="M18 6L6 18M6 6l12 12"/>',
  heart: '<path d="M20.8 4.6a5.5 5.5 0 0 0-7.8 0L12 5.7l-1-1.1a5.5 5.5 0 0 0-7.8 7.8L12 21.2l8.8-8.8a5.5 5.5 0 0 0 0-7.8z"/>',
  spark: '<path d="M12 3l1.9 5.1L19 10l-5.1 1.9L12 17l-1.9-5.1L5 10l5.1-1.9z"/><path d="M19 16.5l.7 1.8 1.8.7-1.8.7L19 21.5l-.7-1.8-1.8-.7 1.8-.7z"/>',
  volume: '<path d="M11 5L6 9H2v6h4l5 4z"/><path d="M15.5 8.5a5 5 0 0 1 0 7M19 5a10 10 0 0 1 0 14"/>',
  upload: '<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M17 8l-5-5-5 5M12 3v12"/>',
  download: '<path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M7 10l5 5 5-5M12 15V3"/>',
  check: '<path d="M20 6L9 17l-5-5"/>',
  link: '<path d="M10 13a5 5 0 0 0 7.5.5l3-3a5 5 0 0 0-7-7l-1.7 1.7"/><path d="M14 11a5 5 0 0 0-7.5-.5l-3 3a5 5 0 0 0 7 7l1.7-1.7"/>',
  code: '<path d="M16 18l6-6-6-6M8 6l-6 6 6 6"/>',
  puzzle: '<path d="M4 7h3.2a2.3 2.3 0 1 1 4.6 0H15v3.2a2.3 2.3 0 1 1 0 4.6V18h-3.2a2.3 2.3 0 1 0-4.6 0H4v-3.2a2.3 2.3 0 1 0 0-4.6z"/>',
  wand: '<path d="M15 4V2M15 16v-2M8 9h2M20 9h2M17.8 11.8l1.4 1.4M17.8 6.2l1.4-1.4M12.2 6.2l-1.4-1.4M3 21l9-9"/>',
  ffwd: '<path d="M13 19l9-7-9-7zM2 19l9-7-9-7z"/>',
  note: '<path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z"/><path d="M14 2v6h6M8 13h8M8 17h5"/>',
  star: '<path d="M12 2.5l2.9 6 6.6.9-4.8 4.6 1.2 6.5L12 17.4l-5.9 3.1 1.2-6.5-4.8-4.6 6.6-.9z"/>',
  grip: '<circle cx="9" cy="6" r="1"/><circle cx="15" cy="6" r="1"/><circle cx="9" cy="12" r="1"/><circle cx="15" cy="12" r="1"/><circle cx="9" cy="18" r="1"/><circle cx="15" cy="18" r="1"/>',
  layers: '<path d="M12 2L2 7l10 5 10-5z"/><path d="M2 17l10 5 10-5M2 12l10 5 10-5"/>',
  asterisk: '<path d="M12 4v16M5.1 8l13.8 8M18.9 8L5.1 16"/>',
  archive: '<rect x="2.5" y="3.5" width="19" height="5" rx="1"/><path d="M4.5 8.5V20h15V8.5M10 12h4"/>',
  palette: '<circle cx="13.5" cy="6.5" r="1.2"/><circle cx="17.5" cy="10.5" r="1.2"/><circle cx="8.5" cy="7.5" r="1.2"/><circle cx="6.5" cy="12.5" r="1.2"/><path d="M12 2a10 10 0 0 0 0 20c1 0 1.7-.8 1.7-1.7 0-.5-.2-.9-.5-1.2-.3-.3-.4-.7-.4-1.1 0-.9.8-1.7 1.7-1.7h2A5.5 5.5 0 0 0 22 10.8C22 5.9 17.5 2 12 2z"/>',
  phoneoff: '<path d="M10.7 13.3a16 16 0 0 0 3.4 2.7l1.3-1.3a2 2 0 0 1 2.1-.4c.9.3 1.8.6 2.7.7a2 2 0 0 1 1.7 2v3a2 2 0 0 1-2.2 2A19.8 19.8 0 0 1 3.1 4.2 2 2 0 0 1 5.1 2h3a2 2 0 0 1 2 1.7c.1.9.4 1.8.7 2.7a2 2 0 0 1-.5 2.1L9 9.8"/><path d="M22 2L2 22"/>',
  micoff: '<path d="M2 2l20 20M9 9v2a3 3 0 0 0 5.1 2.1M15 9.3V5.5a3 3 0 0 0-5.9-.7"/><path d="M17 16.9A7 7 0 0 1 5 11M19 11a7 7 0 0 1-.1 1.2M12 18v3.5"/>',
  caption: '<rect x="2.5" y="5" width="19" height="14" rx="2"/><path d="M7 15h4M14 15h3M7 11h2M12 11h5"/>',
  flame: '<path d="M8.5 14.5A2.5 2.5 0 0 0 11 12c0-1.4-.5-2-1-3-1.1-2.1-.2-4 2-6 .5 2.5 2 4.9 4 6.5 2 1.6 3 3.5 3 5.5a7 7 0 1 1-14 0c0-1.2.4-2.3 1-3.2.3 1.6 1.4 2.7 2.5 2.7z"/>',
};

/* ---------- 角色 ---------- */
const CHARS = {
  lie: {
    id: 'lie', name: '阿烈', img: WOLF, bg: '#cfe4ee', accent: '#6fa8c7',
    title: '夏祭狼 · 町内体育馆教练', creator: '你', chats: '12.8k', likes: '3.4k',
    tags: ['兽人', '夏日祭', '爽朗', '治愈'],
    tagline: '“哟！今晚烟花大会，要不要一起去？”',
    desc: '鸣海镇土生土长的灰狼兽人，二十八岁，镇上体育馆的教练。嗓门大、笑起来眼睛会眯成一条线。身上有几道旧伤疤，是在消防队时留下的，他从不避讳提起。夏日祭期间总在町内会帮忙，手里那把写着「祭」字的团扇几乎不离身。',
    personality: '热情、直率、有点粗线条；照顾人但嘴上不承认；害怕打雷；被夸的时候耳朵会抖。',
    scenario: '夏日祭当晚，{{user}} 在神社石阶下遇见正在帮町内会挂灯笼的阿烈。',
    greetings: [
      '*阿烈把一串灯笼挂上竹竿，转身时团扇差点拍到你脸上。* 哟！吓到你了？抱歉抱歉——*他咧嘴一笑，露出两颗小虎牙。* 你也是来逛夏日祭的吧？我刚忙完，要不要一起去捞金鱼？',
      '*石阶上方试放了一发烟花，照亮了阿烈的侧脸。他眯着眼朝你挥了挥爪子。* 喂——这边！我占到了看烟花最好的位置，就差一个人了。',
      '*雨突然下了起来。阿烈把披在肩上的白衬衫一把罩到你头上。* 别淋着了！……我？我皮厚，没事的。*话音刚落，他就打了个大喷嚏。*',
    ],
    examples: '<START>\n{{user}}: 你的伤疤是怎么来的？\n{{char}}: *挠挠后脑勺* 这个啊，以前在消防队的时候……嘿，别露出那种表情，早就不疼啦！',
    book: 'narumi',
  },
  tuanzi: {
    id: 'tuanzi', name: '团子', sp: 'bear', fur: '#c99a6b', inner: '#f5e2c8', bg: '#f6dcbc',
    title: '面包店熊店长', creator: '小麦', chats: '8.1k', likes: '2.2k',
    tags: ['兽人', '温柔', '美食', '治愈'],
    tagline: '“新出炉的红豆面包，要不要尝一个？”',
    desc: '商店街「团团烘焙」的熊店长，每天凌晨四点开始揉面。说话慢吞吞的，最大的烦恼是试吃太多。',
    personality: '温吞、体贴、爱操心；对甜食没有抵抗力。',
    scenario: '清晨的面包店，{{user}} 是今天第一位客人。',
    greetings: ['*团子从烤箱后探出圆圆的脑袋，围裙上还沾着面粉。* 啊，欢迎光临～今天的红豆面包刚出炉哦，要不要先尝一个？'],
  },
  shuang: {
    id: 'shuang', name: '霜', sp: 'fox', fur: '#f6f2ea', inner: '#ffffff', bg: '#dcd6f2',
    title: '稻荷神社的狐仙', creator: '月见', chats: '21.5k', likes: '6.0k',
    tags: ['奇幻', '傲娇', '神社'],
    tagline: '“凡人，你的愿望……本座勉强听一听。”',
    desc: '在稻荷神社住了三百年的白狐，自称「本座」，嘴上嫌弃人类，却会偷偷保佑每一个来许愿的孩子。',
    personality: '傲娇、毒舌、心软；喜欢油豆腐。',
    scenario: '深夜的神社，{{user}} 来还愿时撞见了坐在鸟居上的霜。',
    greetings: ['*鸟居顶上传来一声轻笑，一条蓬松的白尾巴垂了下来。* 这么晚还来还愿？……哼，本座就勉为其难，听你说说吧。'],
  },
  juzhang: {
    id: 'juzhang', name: '橘长', sp: 'cat', fur: '#f0a65a', inner: '#fde6c8', bg: '#fde0bd',
    title: '深夜食堂老板', creator: '阿九', chats: '5.6k', likes: '1.9k',
    tags: ['日常', '治愈', '美食'],
    tagline: '“今天想吃点什么？菜单上没有的也行。”',
    desc: '只在午夜营业的小食堂老板，胖橘猫一只。只要客人说得出来，他就做得出来。',
    personality: '慵懒、话少、观察力强；会记住每位客人的口味。',
    scenario: '午夜十二点，{{user}} 推开了挂着暖帘的食堂木门。',
    greetings: ['*橘长抬了抬眼皮，尾巴在吧台后面慢悠悠地摆。* ……来了啊。坐吧，今天想吃点什么？'],
  },
  lan: {
    id: 'lan', name: '岚', sp: 'tiger', fur: '#f2a347', inner: '#fff1dc', bg: '#f7cfa8',
    title: '鸣海消防队队长', creator: '你', chats: '9.3k', likes: '2.7k',
    tags: ['兽人', '可靠', '冒险'],
    tagline: '“别怕，跟紧我。”',
    desc: '鸣海消防队现任队长，阿烈的老搭档。沉稳寡言，训练时是魔鬼，下班后会给队员做便当。',
    personality: '沉稳、严格、责任感强；不擅长表达关心。',
    scenario: '台风夜，{{user}} 被困在停电的商店街。',
    greetings: ['*手电筒的光束扫过来，一只高大的老虎蹲到你面前。* 鸣海消防队。能站起来吗？……别怕，跟紧我。'],
  },
};
const CHAR_ORDER = ['lie', 'shuang', 'tuanzi', 'lan', 'juzhang'];

/* ---------- 用户人设（Persona） ---------- */
const PERSONAS = {
  xia: { id: 'xia', name: '夏生', sp: 'rabbit', fur: '#f8f4ee', inner: '#f8cfd3', bg: '#d5e8f3', desc: '刚搬到鸣海镇的大学生，暑假在便利店打工，有点怕生，但对新鲜事充满好奇。' },
  lu: { id: 'lu', name: '阿陆', sp: 'dog', fur: '#d6b28a', inner: '#f6e8d6', bg: '#dcebd2', desc: '四处旅行的摄影师，这次来鸣海镇拍夏日祭的烟花。' },
  me: { id: 'me', name: '我', sp: 'cat', fur: '#9aa3ad', inner: '#e8ecf0', bg: '#e3e6ee', desc: '不使用额外设定，以自己的身份聊天。' },
};

/* ---------- 世界书 ---------- */
const BOOKS = [
  {
    id: 'narumi', name: '鸣海镇设定集', on: true, bound: '阿烈',
    entries: [
      { t: '鸣海镇', keys: ['鸣海镇', '小镇', '镇上'], mode: 'const', on: true, pos: '角色设定后', content: '临海小镇，人口约八千，有一条商店街、一座稻荷神社和一座废弃的灯塔。' },
      { t: '夏日祭', keys: ['夏日祭', '祭典', '庙会'], mode: 'key', on: true, pos: '角色设定后', content: '每年八月第一个周末举办，持续两晚，第二晚有烟花大会。' },
      { t: '烟花大会', keys: ['烟花', '花火'], mode: 'key', on: true, pos: '@深度 4', content: '烟花在海边放，神社后山的旧瞭望台是只有本地人知道的最佳观赏点。' },
      { t: '消防队往事', keys: ['伤疤', '消防', '旧伤'], mode: 'key', on: true, pos: '@深度 4', content: '阿烈二十三岁时在火场救出一只小猫，被掉落的房梁划伤，之后转职为体育教练。' },
      { t: '金鱼摊', keys: ['金鱼'], mode: 'key', on: true, pos: '@深度 4', content: '金鱼摊老板是阿烈的叔叔，总会偷偷多给熟人几条。' },
      { t: '町内会', keys: ['町内会', '灯笼'], mode: 'key', on: false, pos: '角色设定前', content: '负责祭典筹备的居民组织，阿烈是其中最年轻的干事。' },
    ],
  },
  {
    id: 'beast', name: '兽人世界观 · 通用', on: true, bound: '全局',
    entries: [
      { t: '兽人社会', keys: ['兽人'], mode: 'const', on: true, pos: '角色设定前', content: '兽人与人类共同生活，体型差异较大，公共设施有两种尺寸。' },
      { t: '肢体语言', keys: ['耳朵', '尾巴'], mode: 'key', on: true, pos: '@深度 2', content: '耳朵与尾巴的动作会泄露情绪，大多数兽人难以控制。' },
    ],
  },
  { id: 'fantasy', name: '稻荷神社传说', on: false, bound: '霜', entries: [
    { t: '狐仙', keys: ['狐仙', '本座'], mode: 'key', on: true, pos: '角色设定后', content: '神社供奉的白狐已有三百年道行。' },
  ] },
];

/* ---------- 预设 / 提示词编排 ---------- */
const PRESETS = [
  { id: 'immersive', name: '沉浸角色扮演', temp: 0.95, top_p: 0.92, len: 400, ctx: 32 },
  { id: 'default', name: '默认', temp: 0.7, top_p: 1, len: 300, ctx: 16 },
  { id: 'short', name: '简短对白', temp: 0.8, top_p: 0.9, len: 120, ctx: 16 },
  { id: 'novel', name: '小说叙事', temp: 1.05, top_p: 0.95, len: 800, ctx: 64 },
];
const PROMPT_ORDER = [
  { t: '主提示词', d: '你是 {{char}}，与 {{user}} 进行沉浸式角色扮演…', on: true },
  { t: '世界书（设定前）', d: '自动插入', on: true },
  { t: '角色描述', d: '来自角色卡', on: true },
  { t: '角色性格', d: '来自角色卡', on: true },
  { t: '场景', d: '来自角色卡', on: true },
  { t: '用户人设', d: '当前：{{persona}}', on: true },
  { t: '世界书（设定后）', d: '自动插入', on: true },
  { t: '示例对话', d: '来自角色卡', on: true },
  { t: '聊天记录', d: '按上下文长度截断', on: true, lock: true },
  { t: '作者注释', d: '@深度 4', on: true },
  { t: '后置指令', d: '保持角色，不替 {{user}} 说话', on: false },
];

const PROVIDERS = [
  { id: 'ds', name: 'DeepSeek', model: 'deepseek-chat', ok: true },
  { id: 'oai', name: 'OpenAI 兼容接口', model: '自定义', ok: false },
  { id: 'claude', name: 'Claude', model: 'claude-sonnet-5-5', ok: false },
];

const MEMORY = [
  '夏生喜欢草莓味刨冰，不喜欢太甜的苹果糖',
  '夏生怕高，坐摩天轮时会紧张',
  '约好了下周一起去海边灯塔',
];

/* ---------- 初始会话 ---------- */
function makeChats() {
  return [
    {
      id: 'c1', char: 'lie', time: '21:42', branch: '主线',
      msgs: [
        { r: 'ai', who: 'lie', sw: CHARS.lie.greetings.slice(), si: 0 },
        { r: 'user', t: '好啊！不过我捞金鱼超烂的，你可别笑我。' },
        {
          r: 'ai', who: 'lie', si: 0, wi: ['金鱼摊', '夏日祭'], sw: [
            '*阿烈哈哈大笑，用团扇轻轻敲了一下你的脑袋。* 怕什么，有我在！捞不到我就把整个摊子买下来——*他压低声音* 开玩笑的，老板是我叔，会偷偷给我们多放几条。',
            '*阿烈把团扇往腰带里一插，蹲下来挽起袖子。* 看好了，纸网要斜着下水，别跟金鱼较劲……*纸网“噗”地破了个洞。* ……刚才那条不算！',
          ],
        },
      ],
    },
    {
      id: 'g1', group: ['lie', 'tuanzi', 'shuang'], title: '夏日祭小分队', time: '20:15',
      msgs: [
        { r: 'ai', who: 'shuang', si: 0, sw: ['*霜坐在鸟居上晃着尾巴。* 哼，又是一群来许愿的凡人。……你们几个，要不要上来看烟花？这里视野最好。'] },
        { r: 'ai', who: 'tuanzi', si: 0, sw: ['*团子抱着一大袋面包，气喘吁吁地爬上石阶。* 等、等等我！我带了夜宵——'] },
        { r: 'ai', who: 'lie', si: 0, sw: ['*阿烈一把接过团子的纸袋，顺手把你也拉上台阶。* 人齐啦！今晚谁先困谁请刨冰！'] },
      ],
    },
    { id: 'c2', char: 'shuang', time: '昨天', msgs: [{ r: 'ai', who: 'shuang', sw: CHARS.shuang.greetings.slice(), si: 0 }] },
    { id: 'c3', char: 'juzhang', time: '周一', msgs: [{ r: 'ai', who: 'juzhang', sw: CHARS.juzhang.greetings.slice(), si: 0 }] },
  ];
}

/* ---------- 模拟回复 ---------- */
const REPLIES = {
  lie: [
    { k: ['烟花', '花火'], wi: ['烟花大会'], t: '*远处“咻——砰”的一声，夜空炸开一朵金色的花。阿烈的眼睛被映得亮亮的。* 看！今年的第一发！……*他偷偷瞄了你一眼。* 嘿，跟你一起看，好像比往年都好看。' },
    { k: ['伤疤', '疼', '伤'], wi: ['消防队往事'], t: '*阿烈愣了一下，随即笑着摆摆爪子。* 这个？以前在消防队，从火场里抱出一只小猫时被房梁蹭的。早就不疼了——*声音轻了一点。* 不过你会问，我还挺高兴的。' },
    { k: ['累', '难过', '不开心', '烦'], t: '*阿烈没说话，只是在你旁边坐下，把团扇对着你慢慢地扇。* ……累了就歇一会儿。祭典又不会跑掉，我也不会。' },
    { k: ['金鱼'], wi: ['金鱼摊'], t: '*阿烈举起装着两条小红金鱼的塑料袋，得意地晃了晃。* 看！我叔“不小心”多给了一条。给它们起个名字吧？' },
    { t: '*他把衬衫往肩上一甩，朝你伸出爪子。* 走吧，人越来越多了，别走散。……喂，抓紧点，我又不会咬你。*耳朵却悄悄抖了一下。*' },
    { t: '*阿烈挠了挠脸颊上的疤，有点不好意思地别过头。* 你这么认真地看着我干嘛……脸上沾到苹果糖了？' },
    { t: '*他突然停下脚步，指着前面的小摊。* 等等，那家章鱼烧超好吃！我请客——你在这等着，别乱跑啊！*说完就挤进了人群，尾巴在身后晃得飞快。*' },
  ],
  tuanzi: [{ t: '*团子从纸袋里掏出一个还热乎的红豆面包塞给你。* 先垫垫肚子嘛～逛祭典可是体力活！' }],
  shuang: [{ t: '*霜用扇子掩着嘴轻笑。* 两个笨蛋。……喏，这是神社的护身符，今晚别弄丢了。' }],
  juzhang: [{ t: '*橘长把一碗热腾腾的茶泡饭推到你面前，又眯起了眼睛。* ……吃吧。吃完再说。' }],
  lan: [{ t: '*岚把自己的外套披到你身上，拉链一直拉到下巴。* 别逞强。我背你出去。' }],
};
const CONTINUE_TAIL = ' *他想了想，又压低声音补上一句。* 对了，等会儿放完烟花，神社后山有个只有本地人知道的旧瞭望台……要不要一起去？';
const IMPERSONATE = '*我接过他的团扇，学着他的样子扇了两下。* 那说好了，今晚你得负责把我送回家。';

/* ---------- 蜡笔风 SVG 小动物（非主角的占位头像，与主角画风对齐） ---------- */
function critterSVG(c) {
  const ink = '#3a2e2a', s = `stroke="${ink}" stroke-width="3" stroke-linejoin="round" stroke-linecap="round"`;
  const f = c.fur, n = c.inner;
  let ears = '';
  if (c.sp === 'bear') ears = `<circle cx="25" cy="30" r="12" fill="${f}" ${s}/><circle cx="75" cy="30" r="12" fill="${f}" ${s}/><circle cx="25" cy="31" r="5.5" fill="${n}"/><circle cx="75" cy="31" r="5.5" fill="${n}"/>`;
  else if (c.sp === 'rabbit') ears = `<ellipse cx="37" cy="22" rx="8" ry="20" fill="${f}" ${s} transform="rotate(-10 37 22)"/><ellipse cx="63" cy="22" rx="8" ry="20" fill="${f}" ${s} transform="rotate(10 63 22)"/><ellipse cx="37" cy="24" rx="3.5" ry="13" fill="${n}" transform="rotate(-10 37 24)"/><ellipse cx="63" cy="24" rx="3.5" ry="13" fill="${n}" transform="rotate(10 63 24)"/>`;
  else if (c.sp === 'dog') ears = `<ellipse cx="20" cy="50" rx="10" ry="19" fill="${shade(f)}" ${s} transform="rotate(18 20 50)"/><ellipse cx="80" cy="50" rx="10" ry="19" fill="${shade(f)}" ${s} transform="rotate(-18 80 50)"/>`;
  else ears = `<path d="M19 44 L25 11 L45 30 Z" fill="${f}" ${s}/><path d="M81 44 L75 11 L55 30 Z" fill="${f}" ${s}/><path d="M25 35 L28 19 L37 29 Z" fill="${c.sp === 'fox' ? '#f3c3c8' : n}"/><path d="M75 35 L72 19 L63 29 Z" fill="${c.sp === 'fox' ? '#f3c3c8' : n}"/>`;
  const head = c.sp === 'dog'
    ? `<ellipse cx="50" cy="56" rx="31" ry="30" fill="${f}" ${s}/>`
    : `<ellipse cx="50" cy="57" rx="34" ry="29" fill="${f}" ${s}/>`;
  const stripes = c.sp === 'tiger'
    ? `<path d="M50 30v7M42 31l2 6M58 31l-2 6M18 56h7M17 63l7-2M82 56h-7M83 63l-7-2" stroke="${ink}" stroke-width="2.6" stroke-linecap="round"/>` : '';
  const foxMark = c.sp === 'fox' ? `<path d="M36 44q-4 -6 2 -9M64 44q4 -6 -2 -9" stroke="#d9476a" stroke-width="2.2" fill="none" stroke-linecap="round"/>` : '';
  return `<svg viewBox="0 0 100 100" class="critter"><g filter="url(#crayon)">${ears}${head}${stripes}${foxMark}
    <ellipse cx="50" cy="67" rx="16" ry="11.5" fill="${n}"/>
    <path d="M34 53q5 -6 10 0M56 53q5 -6 10 0" fill="none" ${s}/>
    <ellipse cx="50" cy="61.5" rx="4.6" ry="3.2" fill="${ink}"/>
    <path d="M43 67q7 8 14 0" fill="#e07b6a" ${s} stroke-width="2.4"/>
    <ellipse cx="29" cy="65" rx="5.5" ry="3.2" fill="#f2a0a0" opacity=".75"/><ellipse cx="71" cy="65" rx="5.5" ry="3.2" fill="#f2a0a0" opacity=".75"/>
  </g></svg>`;
}
function shade(hex) {
  const v = parseInt(hex.slice(1), 16);
  const r = Math.max(0, (v >> 16) - 40), g = Math.max(0, ((v >> 8) & 255) - 40), b = Math.max(0, (v & 255) - 40);
  return `rgb(${r},${g},${b})`;
}
