"use strict";
/*
 * Leitor de Excel somente-leitura do Nerdora Player (v0.9.31).
 * ExcelJS interpreta o arquivo (valores já calculados, estilos, mescladas,
 * congelamento); a grade é HTML/CSS/JS puro com virtualização de linhas —
 * só as linhas visíveis existem no DOM, então planilha grande não trava.
 * Sem edição, sem recalcular fórmula, sem gráfico/imagem (como antes).
 */

const XLSX_MAX_BYTES = 40 * 1024 * 1024;
const MAX_ROWS = 20000;
const MAX_COLS = 256;
const ROW_HEADER_WIDTH = 44;
const DEFAULT_COL_WIDTH = 64;
const DEFAULT_ROW_HEIGHT = 20;

function colLetter(col) {
  let s = "";
  let n = col;
  while (n > 0) {
    const r = (n - 1) % 26;
    s = String.fromCharCode(65 + r) + s;
    n = Math.floor((n - 1) / 26);
  }
  return s;
}

function parseMerge(range) {
  const m = /^([A-Z]+)(\d+):([A-Z]+)(\d+)$/.exec(String(range || "").toUpperCase());
  if (!m) return null;
  const colOf = (letters) =>
    letters.split("").reduce((acc, ch) => acc * 26 + (ch.charCodeAt(0) - 64), 0);
  return {
    top: parseInt(m[2], 10),
    left: colOf(m[1]),
    bottom: parseInt(m[4], 10),
    right: colOf(m[3]),
  };
}

function argbToCss(argb) {
  if (!argb || typeof argb !== "string") return null;
  const hex = argb.replace(/^#/, "");
  if (hex.length === 8) {
    let a = parseInt(hex.slice(0, 2), 16) / 255;
    // Geradores gravam alfa 00 em cor sólida; nesse caso a cor é opaca.
    if (a === 0) a = 1;
    const r = parseInt(hex.slice(2, 4), 16);
    const g = parseInt(hex.slice(4, 6), 16);
    const b = parseInt(hex.slice(6, 8), 16);
    return a >= 1 ? `rgb(${r},${g},${b})` : `rgba(${r},${g},${b},${a.toFixed(3)})`;
  }
  if (hex.length === 6) return "#" + hex;
  return null;
}

const nfCache = new Map();
function numberFormat(decimals, useGrouping) {
  const key = decimals + "|" + useGrouping;
  if (!nfCache.has(key)) {
    nfCache.set(
      key,
      new Intl.NumberFormat("pt-BR", {
        minimumFractionDigits: decimals,
        maximumFractionDigits: decimals,
        useGrouping: !!useGrouping,
      })
    );
  }
  return nfCache.get(key);
}

function decimalsOf(fmt) {
  const m = /\.([0#]+)/.exec(fmt || "");
  return m ? m[1].length : 0;
}

/** Formata o valor já gravado no arquivo conforme o formato da célula. */
function formatValue(value, numFmt) {
  if (value === null || value === undefined) return "";
  if (value instanceof Date) {
    const fmt = String(numFmt || "").toLowerCase();
    const pad = (n) => String(n).padStart(2, "0");
    const date = `${pad(value.getDate())}/${pad(value.getMonth() + 1)}/${value.getFullYear()}`;
    if (/(^|[^a-z])h{1,2}:[m]/.test(fmt) || fmt.includes("hh")) {
      const time = `${pad(value.getHours())}:${pad(value.getMinutes())}`;
      return fmt.includes("yy") || fmt.includes("dd") ? `${date} ${time}` : time;
    }
    return date;
  }
  if (typeof value === "boolean") return value ? "VERDADEIRO" : "FALSO";
  if (typeof value !== "number") return String(value);

  const fmt = String(numFmt || "General");
  const lower = fmt.toLowerCase();
  if (lower === "general" || fmt === "@") {
    return Number.isInteger(value)
      ? numberFormat(0, true).format(value)
      : new Intl.NumberFormat("pt-BR", { maximumFractionDigits: 10 }).format(value);
  }
  if (fmt.includes("%")) {
    return numberFormat(decimalsOf(fmt), true).format(value * 100) + "%";
  }
  if (/r\$|\$|€|£/.test(lower)) {
    const symbol = lower.includes("r$") ? "R$ " : fmt.includes("€") ? "€ " : fmt.includes("£") ? "£ " : "$ ";
    return symbol + numberFormat(decimalsOf(fmt) || 2, true).format(value);
  }
  if (/[ymdhs]/.test(lower) && /[-/:]/.test(fmt) && !/[#0]/.test(fmt.replace(/[ymdhs]/g, ""))) {
    // Número de série de data do Excel sem tipo Date (raro): converte.
    const epoch = Date.UTC(1899, 11, 30);
    return formatValue(new Date(epoch + value * 86400000), fmt);
  }
  const grouping = fmt.includes(",");
  return numberFormat(decimalsOf(fmt), grouping).format(value);
}

/** Extrai texto exibível de qualquer tipo de célula do ExcelJS. */
function cellText(cell) {
  const value = cell ? cell.value : null;
  if (value === null || value === undefined) return "";
  if (typeof value === "object" && !(value instanceof Date)) {
    if (value.formula !== undefined || value.sharedFormula !== undefined) {
      // Valor já calculado e gravado pelo Excel; sem recalcular.
      return formatValue(value.result, cell.numFmt);
    }
    if (Array.isArray(value.richText)) {
      return value.richText.map((part) => part.text || "").join("");
    }
    if (value.hyperlink !== undefined) return String(value.text || value.hyperlink || "");
    if (value.error !== undefined) return String(value.error);
    if (value.text !== undefined) return String(value.text);
    return "";
  }
  return formatValue(value, cell.numFmt);
}

function borderCss(side) {
  if (!side || !side.style) return null;
  const width =
    side.style === "thick" ? "3px" : side.style === "medium" ? "2px" : "1px";
  const style =
    side.style === "dashed" || side.style === "dotted" || side.style === "double"
      ? side.style
      : "solid";
  const color = argbToCss(side.color && side.color.argb) || "#9a9aa5";
  return `${width} ${style} ${color}`;
}

function extractStyle(cell) {
  const style = {};
  const font = cell.font || {};
  if (font.name) style.fontFamily = font.name;
  if (font.size) style.fontSize = Math.round(font.size * 1.333);
  if (font.bold) style.fontWeight = "700";
  if (font.italic) style.fontStyle = "italic";
  if (font.underline) style.textDecoration = "underline";
  const fontColor = argbToCss(font.color && font.color.argb);
  if (fontColor) style.color = fontColor;

  const fill = cell.fill || {};
  if (fill.type === "pattern" && fill.pattern && fill.pattern !== "none") {
    const bg = argbToCss(fill.fgColor && fill.fgColor.argb);
    if (bg) style.background = bg;
  }

  const alignment = cell.alignment || {};
  if (alignment.horizontal) {
    style.textAlign =
      alignment.horizontal === "centerContinuous" ? "center" : alignment.horizontal;
  }
  if (alignment.vertical) {
    style.alignItems =
      alignment.vertical === "middle"
        ? "center"
        : alignment.vertical === "bottom"
          ? "flex-end"
          : "flex-start";
  }
  style.wrap = !!alignment.wrapText;

  const border = cell.border || {};
  const top = borderCss(border.top);
  const right = borderCss(border.right);
  const bottom = borderCss(border.bottom);
  const left = borderCss(border.left);
  if (top) style.borderTop = top;
  if (right) style.borderRight = right;
  if (bottom) style.borderBottom = bottom;
  if (left) style.borderLeft = left;
  return style;
}

/**
 * Modelo de uma planilha pronto para desenhar: dimensões, larguras, alturas,
 * mescladas, congelamento e células com texto+estilo. Função pura sobre o
 * objeto do ExcelJS — testável em Node.
 */
function buildSheetModel(ws) {
  const totalRows = Math.max(1, ws.rowCount || 1);
  const totalCols = Math.max(1, ws.columnCount || 1);
  const rowCount = Math.min(totalRows, MAX_ROWS);
  const colCount = Math.min(totalCols, MAX_COLS);

  const colWidths = [];
  const colHidden = [];
  for (let c = 1; c <= colCount; c++) {
    const column = ws.getColumn(c);
    colHidden.push(!!column.hidden);
    const width = column.width;
    colWidths.push(
      column.hidden ? 0 : width ? Math.max(8, Math.round(width * 7 + 5)) : DEFAULT_COL_WIDTH
    );
  }

  const rowHeights = [];
  const rowHidden = [];
  for (let r = 1; r <= rowCount; r++) {
    const row = ws.getRow(r);
    rowHidden.push(!!row.hidden);
    rowHeights.push(
      row.hidden ? 0 : row.height ? Math.max(6, Math.round(row.height * 1.333)) : DEFAULT_ROW_HEIGHT
    );
  }

  const merges = new Map(); // "r,c" topo-esquerda -> {rowSpan, colSpan}
  const covered = new Set();
  for (const range of ws.model && ws.model.merges ? ws.model.merges : []) {
    const parsed = parseMerge(range);
    if (!parsed) continue;
    merges.set(parsed.top + "," + parsed.left, {
      rowSpan: parsed.bottom - parsed.top + 1,
      colSpan: parsed.right - parsed.left + 1,
    });
    for (let r = parsed.top; r <= parsed.bottom; r++) {
      for (let c = parsed.left; c <= parsed.right; c++) {
        if (r !== parsed.top || c !== parsed.left) covered.add(r + "," + c);
      }
    }
  }

  let frozen = { x: 0, y: 0 };
  for (const view of ws.views || []) {
    if (view && (view.xSplit || view.ySplit)) {
      frozen = { x: view.xSplit || 0, y: view.ySplit || 0 };
      break;
    }
  }

  const cells = new Map();
  ws.eachRow({ includeEmpty: false }, (row, rowNumber) => {
    if (rowNumber > rowCount) return;
    row.eachCell({ includeEmpty: false }, (cell, colNumber) => {
      if (colNumber > colCount) return;
      const text = cellText(cell);
      const style = extractStyle(cell);
      if (text === "" && !style.background && !style.borderTop && !style.borderBottom) return;
      cells.set(rowNumber + "," + colNumber, { text, style });
    });
  });

  return {
    name: ws.name,
    rowCount,
    colCount,
    truncatedRows: totalRows > MAX_ROWS,
    truncatedCols: totalCols > MAX_COLS,
    colWidths,
    colHidden,
    rowHeights,
    rowHidden,
    merges,
    covered,
    frozen,
    cells,
  };
}

/* ---------------- Desenho (só no navegador/WebView) ---------------- */

function initViewer() {
  const bridge = window.NerdoraDoc || {};
  const progress = (stage) => { try { bridge.onProgress && bridge.onProgress(stage); } catch (_) {} };
  const fail = (msg) => { try { bridge.onError && bridge.onError(msg); } catch (_) {} };

  const tabsEl = document.getElementById("tabs");
  const colHeaderEl = document.getElementById("colHeaderInner");
  const frozenEl = document.getElementById("frozenRows");
  const wrapEl = document.getElementById("gridWrap");
  const spacerEl = document.getElementById("spacer");
  const noticeEl = document.getElementById("notice");
  const zoomLabel = document.getElementById("zoomLabel");

  let workbook = null;
  let model = null;
  let zoom = 1;
  let rowOffsets = []; // soma acumulada das alturas (sem zoom)
  let colOffsets = [];
  let renderQueued = false;

  function computeOffsets() {
    rowOffsets = [0];
    for (let r = 0; r < model.rowCount; r++) rowOffsets.push(rowOffsets[r] + model.rowHeights[r]);
    colOffsets = [ROW_HEADER_WIDTH];
    for (let c = 0; c < model.colCount; c++) colOffsets.push(colOffsets[c] + model.colWidths[c]);
  }

  function totalWidth() { return colOffsets[model.colCount] * zoom; }
  function totalHeight() { return rowOffsets[model.rowCount] * zoom; }

  function cellElement(r, c) {
    const key = r + "," + c;
    const merge = model.merges.get(key);
    let width = 0;
    const colSpan = merge ? merge.colSpan : 1;
    for (let i = 0; i < colSpan && c + i <= model.colCount; i++) width += model.colWidths[c + i - 1];
    let height = 0;
    const rowSpan = merge ? merge.rowSpan : 1;
    for (let i = 0; i < rowSpan && r + i <= model.rowCount; i++) height += model.rowHeights[r + i - 1];

    const el = document.createElement("div");
    el.className = "cell";
    el.style.width = width * zoom + "px";
    el.style.height = height * zoom + "px";
    el.style.flex = "0 0 auto";
    if (c <= model.frozen.x) {
      el.classList.add("frozenCol");
      el.style.left = colOffsets[c - 1] * zoom + "px";
    }
    if (merge) el.classList.add("merged");

    const data = model.cells.get(key);
    if (data) {
      const s = data.style;
      if (s.fontFamily) el.style.fontFamily = s.fontFamily + ", sans-serif";
      el.style.fontSize = ((s.fontSize || 14) * zoom) + "px";
      if (s.fontWeight) el.style.fontWeight = s.fontWeight;
      if (s.fontStyle) el.style.fontStyle = s.fontStyle;
      if (s.textDecoration) el.style.textDecoration = s.textDecoration;
      if (s.color) el.style.color = s.color;
      if (s.background) el.style.background = s.background;
      if (s.textAlign) el.style.justifyContent =
        s.textAlign === "center" ? "center" : s.textAlign === "right" ? "flex-end" : "flex-start";
      if (s.alignItems) el.style.alignItems = s.alignItems;
      if (s.borderTop) el.style.borderTop = s.borderTop;
      if (s.borderRight) el.style.borderRight = s.borderRight;
      if (s.borderBottom) el.style.borderBottom = s.borderBottom;
      if (s.borderLeft) el.style.borderLeft = s.borderLeft;
      const span = document.createElement("span");
      span.className = s.wrap ? "cellText wrap" : "cellText";
      span.textContent = data.text;
      el.appendChild(span);
      el.title = data.text;
    }
    return el;
  }

  function rowElement(r) {
    const row = document.createElement("div");
    row.className = "gridRow";
    row.style.height = model.rowHeights[r - 1] * zoom + "px";
    row.style.width = totalWidth() + "px";

    const header = document.createElement("div");
    header.className = "rowHeader";
    header.style.width = ROW_HEADER_WIDTH * zoom + "px";
    header.style.fontSize = 11 * zoom + "px";
    header.textContent = String(r);
    row.appendChild(header);

    for (let c = 1; c <= model.colCount; c++) {
      if (model.colHidden[c - 1]) continue;
      if (model.covered.has(r + "," + c)) {
        const filler = document.createElement("div");
        filler.className = "cell covered";
        filler.style.width = model.colWidths[c - 1] * zoom + "px";
        filler.style.height = model.rowHeights[r - 1] * zoom + "px";
        filler.style.flex = "0 0 auto";
        if (c <= model.frozen.x) {
          filler.classList.add("frozenCol");
          filler.style.left = colOffsets[c - 1] * zoom + "px";
        }
        row.appendChild(filler);
        continue;
      }
      row.appendChild(cellElement(r, c));
    }
    return row;
  }

  function renderColHeader() {
    colHeaderEl.innerHTML = "";
    colHeaderEl.style.width = totalWidth() + "px";
    const corner = document.createElement("div");
    corner.className = "colHeaderCell corner";
    corner.style.width = ROW_HEADER_WIDTH * zoom + "px";
    colHeaderEl.appendChild(corner);
    for (let c = 1; c <= model.colCount; c++) {
      if (model.colHidden[c - 1]) continue;
      const el = document.createElement("div");
      el.className = "colHeaderCell";
      el.style.width = model.colWidths[c - 1] * zoom + "px";
      el.style.fontSize = 11 * zoom + "px";
      if (c <= model.frozen.x) {
        el.classList.add("frozenCol");
        el.style.left = colOffsets[c - 1] * zoom + "px";
      }
      el.textContent = colLetter(c);
      colHeaderEl.appendChild(el);
    }
  }

  function renderFrozenRows() {
    frozenEl.innerHTML = "";
    if (!model.frozen.y) { frozenEl.style.display = "none"; return; }
    frozenEl.style.display = "block";
    const inner = document.createElement("div");
    inner.id = "frozenInner";
    inner.style.width = totalWidth() + "px";
    for (let r = 1; r <= Math.min(model.frozen.y, model.rowCount); r++) {
      if (!model.rowHidden[r - 1]) inner.appendChild(rowElement(r));
    }
    frozenEl.appendChild(inner);
    syncHorizontal();
  }

  function syncHorizontal() {
    const x = wrapEl.scrollLeft;
    colHeaderEl.style.transform = `translateX(${-x}px)`;
    const frozenInner = document.getElementById("frozenInner");
    if (frozenInner) frozenInner.style.transform = `translateX(${-x}px)`;
  }

  function visibleRowRange() {
    const top = wrapEl.scrollTop / zoom + rowOffsets[Math.min(model.frozen.y, model.rowCount)];
    const bottom = top + wrapEl.clientHeight / zoom;
    let lo = Math.min(model.frozen.y, model.rowCount) + 1;
    let hi = model.rowCount;
    // Busca binária nas somas acumuladas.
    let a = lo, b = model.rowCount;
    while (a < b) {
      const mid = (a + b) >> 1;
      if (rowOffsets[mid] <= top) a = mid + 1; else b = mid;
    }
    const first = Math.max(lo, a - 2);
    a = first; b = model.rowCount;
    while (a < b) {
      const mid = (a + b) >> 1;
      if (rowOffsets[mid] < bottom) a = mid + 1; else b = mid;
    }
    const last = Math.min(hi, a + 2);
    return [first, last];
  }

  function renderVisible() {
    renderQueued = false;
    if (!model) return;
    const frozenHeight = rowOffsets[Math.min(model.frozen.y, model.rowCount)];
    spacerEl.style.width = totalWidth() + "px";
    spacerEl.style.height = (totalHeight() - frozenHeight * zoom) + "px";
    spacerEl.innerHTML = "";
    const [first, last] = visibleRowRange();
    for (let r = first; r <= last; r++) {
      if (model.rowHidden[r - 1]) continue;
      const row = rowElement(r);
      row.style.position = "absolute";
      row.style.top = ((rowOffsets[r - 1] - frozenHeight) * zoom) + "px";
      row.style.left = "0";
      spacerEl.appendChild(row);
    }
    syncHorizontal();
  }

  function queueRender() {
    if (renderQueued) return;
    renderQueued = true;
    requestAnimationFrame(renderVisible);
  }

  function selectSheet(index) {
    progress("desenhando");
    const ws = workbook.worksheets[index];
    model = buildSheetModel(ws);
    computeOffsets();
    Array.from(tabsEl.children).forEach((tab, i) =>
      tab.classList.toggle("active", i === index));
    const notices = [];
    if (model.truncatedRows) notices.push(`Mostrando as primeiras ${MAX_ROWS} linhas.`);
    if (model.truncatedCols) notices.push(`Mostrando as primeiras ${MAX_COLS} colunas.`);
    noticeEl.textContent = notices.join(" ");
    noticeEl.style.display = notices.length ? "block" : "none";
    wrapEl.scrollTop = 0;
    wrapEl.scrollLeft = 0;
    renderColHeader();
    renderFrozenRows();
    renderVisible();
  }

  function setZoom(value) {
    zoom = Math.min(3, Math.max(0.3, value));
    zoomLabel.textContent = Math.round(zoom * 100) + "%";
    renderColHeader();
    renderFrozenRows();
    renderVisible();
  }

  document.getElementById("zoomIn").addEventListener("click", () => setZoom(zoom * 1.25));
  document.getElementById("zoomOut").addEventListener("click", () => setZoom(zoom / 1.25));
  document.getElementById("zoomFit").addEventListener("click", () => {
    if (!model) return;
    const fit = wrapEl.clientWidth / colOffsets[model.colCount];
    setZoom(Math.min(1.5, fit));
    wrapEl.scrollLeft = 0;
  });
  wrapEl.addEventListener("scroll", queueRender, { passive: true });
  window.addEventListener("resize", queueRender);

  (async () => {
    try {
      if (typeof ExcelJS === "undefined") throw new Error("Motor de planilha não carregou.");
      progress("lendo");
      const response = await fetch("/documento");
      if (!response.ok) throw new Error("Não foi possível ler o arquivo XLSX.");
      const buffer = await response.arrayBuffer();
      if (!buffer.byteLength) throw new Error("O arquivo XLSX está vazio.");
      if (buffer.byteLength > XLSX_MAX_BYTES) {
        throw new Error("Esta planilha tem mais de 40 MB, acima do limite do leitor interno. Use “Abrir em outro app” no topo.");
      }
      progress("interpretando");
      workbook = new ExcelJS.Workbook();
      await workbook.xlsx.load(buffer);
      if (!workbook.worksheets.length) throw new Error("A planilha não tem nenhuma aba.");
      tabsEl.innerHTML = "";
      workbook.worksheets.forEach((ws, index) => {
        const tab = document.createElement("button");
        tab.className = "tab";
        tab.textContent = ws.name;
        tab.addEventListener("click", () => selectSheet(index));
        tabsEl.appendChild(tab);
      });
      selectSheet(0);
      try { bridge.onRendered && bridge.onRendered(workbook.worksheets.length); } catch (_) {}
    } catch (error) {
      console.error(error);
      fail(error && error.message ? error.message : String(error));
    }
  })();
}

if (typeof document !== "undefined" && document.getElementById("gridWrap")) {
  initViewer();
}
if (typeof module !== "undefined" && module.exports) {
  module.exports = { buildSheetModel, formatValue, cellText, colLetter, parseMerge };
}
