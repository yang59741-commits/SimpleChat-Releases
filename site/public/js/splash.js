// 与 App 的 SplashCalendar.kt、SplashChineseFestivals.kt 同一套规则：给一个日期，算出今天是什么日子。
window.fuOccasion = (() => {
  const { lunar, terms, regional } = window.FU_SPLASH;
  const DAY = 864e5;
  const FESTIVALS = ["DRAGON_HEAD", "FLOWER_FESTIVAL", "SHANGSI", "BUDDHA_BIRTHDAY", "DRAGON_BOAT", "SUN_CLOTHES", "QIXI",
    "ZHONGYUAN", "MID_AUTUMN", "DOUBLE_NINTH", "WINTER_CLOTHES", "XIAYUAN"];
  const TERMS = ["MINOR_COLD", "GREAT_COLD", "SPRING_BEGINS", "RAIN_WATER", "INSECTS_AWAKEN", "SPRING_EQUINOX", "QINGMING",
    "GRAIN_RAIN", "SUMMER_BEGINS", "GRAIN_BUDS", "GRAIN_IN_EAR", "SUMMER_SOLSTICE", "MINOR_HEAT", "MAJOR_HEAT", "AUTUMN_BEGINS",
    "END_HEAT", "WHITE_DEW", "AUTUMN_EQUINOX", "COLD_DEW", "FROST_DESCENT", "WINTER_BEGINS", "LIGHT_SNOW", "HEAVY_SNOW", "WINTER_SOLSTICE"];
  const FIRST = { 101: "NEW_YEAR", 214: "VALENTINE", 501: "LABOUR", 601: "CHILDREN", 1001: "NATIONAL_DAY", 1031: "HALLOWEEN",
    1224: "CHRISTMAS_EVE", 1225: "CHRISTMAS", 1231: "YEAR_END" };
  const FIXED = { 124: "EDUCATION", 202: "WETLANDS", 213: "RADIO", 227: "POLAR_BEAR", 303: "HINAMATSURI", 308: "WOMEN", 312: "ARBOR",
    314: "WHITE_DAY", 316: "PANDA", 317: "ST_PATRICK", 320: "HAPPINESS", 321: "FORESTS", 322: "WATER", 323: "WEATHER", 401: "APRIL_FOOLS",
    407: "HEALTH", 413: "SONGKRAN", 415: "ART", 420: "CHINESE_LANGUAGE", 422: "EARTH", 423: "BOOK", 424: "SPACE_CHINA", 425: "PENGUIN",
    429: "DANCE", 430: "JAZZ", 504: "YOUTH", 505: "KOINOBORI", 512: "NURSE", 515: "FAMILY_DAY", 518: "MUSEUM", 519: "TOURISM",
    520: "LOVE_520", 521: "TEA", 522: "BIODIVERSITY", 525: "FOOTBALL", 603: "BICYCLE", 605: "ENVIRONMENT", 608: "OCEANS", 616: "SEA_TURTLE",
    701: "JULY_FIRST", 707: "TANABATA", 714: "FRANCE_DAY", 720: "MOON", 729: "TIGER", 730: "FRIENDSHIP", 801: "AUGUST_FIRST", 808: "CAT",
    812: "ELEPHANT", 813: "WOLF", 819: "DOCTORS", 826: "DOG", 910: "TEACHERS", 921: "PEACE", 927: "TOURISM_WORLD", 1004: "ANIMAL_DAY",
    1009: "POST", 1016: "FOOD", 1102: "DAY_OF_DEAD", 1110: "SCIENCE", 1115: "SHICHIGOSAN", 1121: "TELEVISION", 1205: "VOLUNTEERS",
    1211: "MOUNTAINS", 1226: "BOXING_DAY" };

  const at = (y, mmdd) => Date.UTC(y, Math.floor(mmdd / 100) - 1, mmdd % 100);
  const monthDay = (t) => { const d = new Date(t); return (d.getUTCMonth() + 1) * 100 + d.getUTCDate(); };

  function term(y, m, d) {
    const days = terms[y];
    if (!days) return null;
    const i = days.slice((m - 1) * 2, m * 2).indexOf(d);
    return i < 0 ? null : TERMS[(m - 1) * 2 + i];
  }

  function chinese(t, y, m, d) {
    const row = lunar[y];
    if (!row) return null;
    const [littleNewYear, springFestival, ...rest] = row;
    if (m === 4 || m === 12) {
      const now = term(y, m, d);
      if (now === "QINGMING" || now === "WINTER_SOLSTICE") return now;
    }
    if (m === 1 || m === 12) {
      const later = t + 15 * DAY;
      if (monthDay(later) === lunar[new Date(later).getUTCFullYear()]?.[0]) return "LABA";
    }
    if (m <= 3) {
      const little = { 0: "LITTLE_NEW_YEAR", 1: "LITTLE_NEW_YEAR", 2: "TOFU_DAY", 5: "PAPER_CUTTING" }[(t - at(y, littleNewYear)) / DAY];
      if (little) return little;
      const spring = { "-1": "NEW_YEAR_EVE", 0: "SPRING_FESTIVAL", 1: "VISITING_HOME", 2: "SPRING_FESTIVAL", 3: "SPRING_FESTIVAL",
        4: "WELCOME_FORTUNE", 5: "SPRING_FESTIVAL", 6: "RENRI", 14: "LANTERN", 24: "GRANARY" }[(t - at(y, springFestival)) / DAY];
      if (spring) return spring;
    }
    return FESTIVALS[rest.indexOf(m * 100 + d)] || null;
  }

  function easter(y) {
    const a = y % 19, b = Math.floor(y / 100), c = y % 100;
    const g = Math.floor((b - Math.floor((b + 8) / 25) + 1) / 3);
    const h = (19 * a + b - Math.floor(b / 4) - g + 15) % 30;
    const l = (32 + 2 * (b % 4) + 2 * Math.floor(c / 4) - h - (c % 4)) % 7;
    const n = h + l - 7 * Math.floor((a + 11 * h + 22 * l) / 451) + 114;
    return Date.UTC(y, Math.floor(n / 31) - 1, (n % 31) + 1);
  }

  function solar(t, y, m, d, week) {
    const mmdd = m * 100 + d;
    if (FIRST[mmdd]) return FIRST[mmdd];
    if (t === easter(y)) return "EASTER";
    if (t === easter(y) - 47 * DAY) return "CARNIVAL";
    if (m === 11 && d >= 22 && d <= 28 && week === 4) return "THANKSGIVING";
    const local = (regional[y] || []).indexOf(mmdd);
    if (local >= 0) return ["HOLI", "DIWALI", "EID", "EID"][local];
    const now = term(y, m, d);
    if (now) return now;
    if ((m === 5 || m === 10) && d >= 8 && d <= 14 && week === 6) return "MIGRATORY_BIRDS";
    if (m === 8 && d >= 25 && week === 3) return "TOMATINA";
    if (m === 9 && d >= 15 && d <= 21 && week === 6) return "RED_PANDA";
    if (m === 9 && d >= 17 && d <= 23 && week === 0) return "OKTOBERFEST";
    if (FIXED[mmdd]) return FIXED[mmdd];
    return mmdd >= 1002 && mmdd <= 1007 ? "NATIONAL_DAY" : null;
  }

  // 没有特别的日子时，返回当季的装扮。
  return (y, m, d) => {
    const t = Date.UTC(y, m - 1, d);
    const week = new Date(t).getUTCDay();
    if (week === 0 && m === 5 && d >= 8 && d <= 14) return "MOTHER";
    if (week === 0 && m === 6 && d >= 15 && d <= 21) return "FATHER";
    return chinese(t, y, m, d) || solar(t, y, m, d, week) || ["WINTER", "SPRING", "SUMMER", "AUTUMN"][Math.floor((m % 12) / 3)];
  };
})();
