// The forge's page. No framework and no build step: the core serves this file as it is.
// Everything shown comes from /auth and /api (contracts/core-api.md); everything from there is set as
// text, never as markup, because it includes what models and people wrote.

const $ = (id) => document.getElementById(id)
let me = null
let current = { conversation: null, change: null, lastStep: 0 }
const timers = new Set()

function el(tag, text, cls) {
  const e = document.createElement(tag)
  if (text !== undefined && text !== null) e.textContent = String(text)
  if (cls) e.className = cls
  return e
}

/** What follows a person's name when an act of theirs was made through an actor (spec 003). */
function through(acting) {
  if (!acting) return ""
  return ` through ${acting.actor}${acting.reference ? ` (“${acting.reference}”)` : ""}`
}

async function api(method, path, body) {
  const headers = {}
  if (method !== "GET") headers["X-Forge-Csrf"] = me?.csrf ?? ""
  if (body !== undefined) headers["Content-Type"] = "application/json"
  const r = await fetch(path, { method, headers, body: body === undefined ? undefined : JSON.stringify(body), credentials: "same-origin" })
  if (r.status === 401) {
    location.href = `/auth/sign-in?return=${encodeURIComponent(location.pathname + location.hash)}`
    throw new Error("signed out")
  }
  const text = await r.text()
  let data = null
  try { data = text ? JSON.parse(text) : null } catch { data = text }
  if (!r.ok) throw Object.assign(new Error(typeof data === "string" ? data : (data?.error ?? `HTTP ${r.status}`)), { status: r.status, data })
  return data
}

function every(ms, fn) {
  const id = setInterval(fn, ms)
  timers.add(id)
  return () => { clearInterval(id); timers.delete(id) }
}

// ── start ────────────────────────────────────────────────────────────────────

async function start() {
  me = await api("GET", "/auth/me")
  $("who").textContent = me.name
  $("sign-out").hidden = false
  $("loading").hidden = true
  if (!me.builder) return showUser()
  $("builder").hidden = false
  $("copy-own-token").onclick = copyToken
  $("new-conversation").onclick = newConversation
  $("conversations").onchange = () => openConversation($("conversations").value)
  $("say").onsubmit = send
  $("tab-talk").onclick = () => showTab("talk")
  $("tab-change").onclick = () => showTab("change")
  $("cancel").onclick = cancelChange
  await Promise.all([loadInstance(), loadChanges(), loadConversations()])
  every(5000, () => { loadInstance(); loadChanges() })
  const hash = location.hash.slice(1)
  if (hash.startsWith("c-")) openChange(hash)
}

async function showUser() {
  $("user").hidden = false
  $("user-not-builder").hidden = false
  const t = await api("GET", "/auth/token")
  $("user-address").textContent = t.application ? `The application answers at ${t.application}.` : "There is no application yet."
  $("user-token").textContent = t.accessToken
  $("copy-token").onclick = () => navigator.clipboard.writeText(t.accessToken)
}

async function copyToken() {
  const t = await api("GET", "/auth/token")
  await navigator.clipboard.writeText(t.accessToken)
  $("copy-own-token").textContent = "Copied"
  setTimeout(() => ($("copy-own-token").textContent = "Copy my token"), 1500)
}

function showTab(which) {
  $("talk").hidden = which !== "talk"
  $("change").hidden = which !== "change"
  $("tab-talk").classList.toggle("active", which === "talk")
  $("tab-change").classList.toggle("active", which === "change")
}

// ── the instance ─────────────────────────────────────────────────────────────

async function loadInstance() {
  const i = await api("GET", "/api/instance")
  const dl = $("instance")
  dl.replaceChildren()
  const row = (k, v, link) => {
    dl.append(el("dt", k))
    const dd = el("dd")
    if (link) { const a = el("a", v); a.href = link; a.target = "_blank"; a.rel = "noopener"; dd.append(a) } else dd.textContent = v
    dl.append(dd)
  }
  const states = { none: "No application yet", changing: "Being built", running: "Running", failed: "Failed" }
  row("Application", states[i.application] ?? i.application)
  if (i.running) row("Version", `${i.running.version} (${i.running.commit.slice(0, 7)})`)
  if (i.address) row("Address", i.address, i.address)
  if (i.repository) row("Repository", i.repository.replace("https://github.com/", ""), i.repository)
  if (i.changeInProgress) row("In progress", i.changeInProgress)
  if (i.address) dl.append(el("dd", "It answers anyone with a token for the application-user role.", "muted"))
  const warn = $("reachability")
  warn.hidden = i.reachability.length === 0
  warn.textContent = i.reachability.length ? "At start-up the core could not: " + i.reachability.join("; ") : ""
  renderPurpose(i.purpose)
}

function renderPurpose(p) {
  const box = $("purpose")
  box.replaceChildren()
  if (!p) { box.append(el("p", "The instance has no purpose yet. Tell it what it is for.", "muted")); return }
  box.append(el("p", `Revision ${p.revision}. ${p.summary}`))
  const ul = el("ul", null, "ops-list")
  for (const o of p.operations) ul.append(el("li", `${o.method} ${o.path}: ${o.does}`))
  box.append(ul)
}

async function loadChanges() {
  const list = await api("GET", "/api/changes")
  const ol = $("changes")
  ol.replaceChildren()
  if (list.length === 0) ol.append(el("li", "None yet.", "muted"))
  for (const c of list) {
    const li = el("li", null, `change ${c.stage}`)
    const a = el("a", `${c.id}: ${c.stage}`)
    a.href = `#${c.id}`
    a.onclick = (e) => { e.preventDefault(); openChange(c.id) }
    li.append(a, el("div", c.request.slice(0, 140), "muted"))
    if (c.acting) li.append(el("div", `Confirmed by ${c.confirmedBy}${through(c.acting)}`, "muted"))
    if (c.outcome) li.append(el("div", c.outcome, "muted"))
    ol.append(li)
  }
}

// ── conversations ────────────────────────────────────────────────────────────

async function loadConversations() {
  const list = await api("GET", "/api/conversations")
  const sel = $("conversations")
  sel.replaceChildren()
  for (const c of list) {
    const o = el("option", `${(c.startedAt ?? "").slice(0, 16).replace("T", " ")} ${c.lastMessage ? "· " + c.lastMessage.slice(0, 50) : ""}`)
    o.value = c.id
    sel.append(o)
  }
  if (list.length === 0) await newConversation()
  else await openConversation(list[0].id)
}

async function newConversation() {
  const c = await api("POST", "/api/conversations")
  await loadConversationsKeeping(c.id)
}

async function loadConversationsKeeping(id) {
  const list = await api("GET", "/api/conversations")
  const sel = $("conversations")
  sel.replaceChildren()
  for (const c of list) {
    const o = el("option", `${(c.startedAt ?? "").slice(0, 16).replace("T", " ")} ${c.lastMessage ? "· " + c.lastMessage.slice(0, 50) : ""}`)
    o.value = c.id
    sel.append(o)
  }
  sel.value = id
  await openConversation(id)
}

async function openConversation(id) {
  current.conversation = id
  const c = await api("GET", `/api/conversations/${id}`)
  const ol = $("turns")
  ol.replaceChildren()
  for (const t of c.turns) {
    try {
      ol.append(await renderTurn(t))
    } catch (err) {
      // A turn that cannot be drawn says so, and the rest of the conversation is still shown.
      console.error("could not draw a turn", t.id, err)
      ol.append(el("li", `${t.askedByName}${through(t.acting)}: ${t.text}\n(This turn could not be shown: ${err.message})`, "turn warn"))
    }
  }
  const pending = c.turns.find((t) => (t.status ?? "pending") === "pending")
  if (pending) watchTurn(pending.id)
  ol.lastElementChild?.scrollIntoView({ block: "end" })
}

async function send(e) {
  e.preventDefault()
  const text = $("text").value.trim()
  if (!text) return
  $("send").disabled = true
  try {
    const r = await api("POST", `/api/conversations/${current.conversation}/messages`, { text })
    $("text").value = ""
    await openConversation(current.conversation)
    watchTurn(r.id)
  } catch (err) {
    alert(err.message)
  } finally {
    $("send").disabled = false
  }
}

function watchTurn(id) {
  const stop = every(2000, async () => {
    const t = await api("GET", `/api/turns/${id}`)
    if (t.status !== "pending") { stop(); openConversation(current.conversation); loadInstance() }
  })
}

async function renderTurn(t) {
  const li = el("li", null, `turn ${t.status}`)
  li.append(el("div", `${t.askedByName}${through(t.acting)}: ${t.text}`, "asked"))
  if (t.status === "pending") li.append(el("div", "Working on it…", "muted"))
  if (t.answer) li.append(el("div", t.answer, "answer"))
  if (t.status === "not-answered") li.append(el("div", `Not answered: ${t.notAnsweredBecause}`, "warn"))
  if (t.basis?.length) {
    const d = el("details")
    d.append(el("summary", `What this rests on (${t.basis.length})`))
    const ul = el("ul")
    for (const b of t.basis) ul.append(el("li", `${b.at.slice(11, 19)} ${b.tool}: ${b.what}`))
    d.append(ul)
    li.append(d)
  }
  if (t.duringChange) li.append(el("div", `A change (${t.duringChange}) was in progress.`, "muted"))
  if (t.status !== "pending") li.append(el("div", `${((t.tookMs ?? 0) / 1000).toFixed(1)}s · ${t.usage.input + t.usage.output} tokens`, "muted small"))
  if (t.proposalId) li.append(await renderProposal(t.proposalId))
  return li
}

// ── proposals ────────────────────────────────────────────────────────────────

function describeStep(s) {
  if (s.publish) return `Publish to ${s.publish}: ${JSON.stringify(s.message)}`
  if (s.expectMessage) return `Expect on ${s.expectMessage} within ${s.within}s a message including ${JSON.stringify(s.includes)}`
  const params = Object.entries(s.params ?? {}).map(([k, v]) => `${k}=${v}`).join(", ")
  const body = s.body ? ` with ${JSON.stringify(s.body)}` : ""
  const e = s.expect ?? {}
  let expect = `answers ${e.status}`
  if (e.body?.equals !== undefined && e.body.equals !== null) expect += `, body ${JSON.stringify(e.body.equals)}`
  else if (e.body?.includes) expect += `, including ${JSON.stringify(e.body.includes)}`
  else if (e.body?.text) expect += `, text "${e.body.text}"`
  else if (e.body?.conveys) expect += `, conveying: ${e.body.conveys}`
  if (e.eventually) expect += ` (within ${e.eventually}s)`
  return `As ${s.as}, ${s.call}${params ? ` (${params})` : ""}${body}: ${expect}`
}

async function renderProposal(id) {
  const v = await api("GET", `/api/proposals/${id}`)
  const p = v.proposal
  // Every list the proposal may leave out when empty, filled in so nothing below reads a missing one.
  p.purpose.operations ??= []; p.purpose.checks ??= []; p.purpose.leftOut ??= []; p.purpose.records ??= []; p.purpose.topics ??= []
  const d0 = p.difference ?? {}
  d0.operations = { added: [], altered: [], removed: [], ...(d0.operations ?? {}) }
  d0.checks = { new: [], altered: [], removed: [], unchanged: [], ...(d0.checks ?? {}) }
  p.difference = d0
  const node = $("proposal-template").content.firstElementChild.cloneNode(true)
  node.querySelector(".pid").textContent = id
  node.querySelector(".status").textContent = v.acting ? `${v.status} by ${v.decidedBy}${through(v.acting)}` : v.status
  node.querySelector(".summary").textContent = `Revision ${p.purpose.revision}: ${p.purpose.summary}`
  const d = p.difference
  const words = (xs) => (xs.length ? xs.join(", ") : "none")
  node.querySelector(".difference").textContent =
    `Operations added ${words(d.operations.added)}; altered ${words(d.operations.altered)}; removed ${words(d.operations.removed)}. ` +
    `Checks new ${words(d.checks.new)}; altered ${words(d.checks.altered)}; removed ${words(d.checks.removed)}; unchanged ${words(d.checks.unchanged)}.`
  const tbody = node.querySelector(".ops tbody")
  for (const o of p.purpose.operations) {
    const tr = el("tr")
    tr.append(el("td", `${o.method} ${o.path}`), el("td", o.effect + (o.answeredBy === "agent" ? " (an agent answers)" : "")), el("td", o.does ?? ""))
    tbody.append(tr)
  }
  const left = node.querySelector(".left")
  if (p.purpose.leftOut.length) {
    left.append(el("h4", "Left out"))
    const ul = el("ul")
    for (const l of p.purpose.leftOut) ul.append(el("li", `${l.what}: ${l.why}`))
    left.append(ul)
  }
  const checks = node.querySelector(".checks")
  for (const c of p.purpose.checks) {
    const marks = { new: "new", altered: "altered", unchanged: "unchanged" }
    const mark = Object.keys(marks).find((k) => d.checks[k].includes(c.id)) ?? ""
    const li = el("li")
    li.append(el("strong", c.title), el("span", mark ? ` (${mark})` : "", "muted"))
    const steps = el("ol")
    for (const s of c.steps) steps.append(el("li", describeStep(s)))
    li.append(steps)
    checks.append(li)
  }
  const blocked = node.querySelector(".blocked")
  const actions = node.querySelector(".actions")
  if (v.status !== "open") actions.hidden = true
  if (v.cannotConfirm && v.status === "open") {
    blocked.textContent = v.cannotConfirm === "stale"
      ? "The purpose has changed since this proposal was made. Ask again for a new one."
      : "A change is in progress. This can be confirmed when it has ended."
    node.querySelector(".confirm").disabled = true
  }
  if (v.changeId) {
    const a = el("a", `Change ${v.changeId}`)
    a.href = `#${v.changeId}`
    a.onclick = (e) => { e.preventDefault(); openChange(v.changeId) }
    blocked.replaceChildren(a)
  }
  node.querySelector(".confirm").onclick = async () => {
    try {
      const r = await api("POST", `/api/proposals/${id}/confirm`)
      loadInstance(); loadChanges()
      openChange(r.id)
    } catch (err) { alert(err.message) }
  }
  node.querySelector(".discard").onclick = async () => {
    await api("POST", `/api/proposals/${id}/discard`)
    openConversation(current.conversation)
  }
  return node
}

// ── a change ─────────────────────────────────────────────────────────────────

let stopWatching = null

async function openChange(id) {
  stopWatching?.()
  current.change = id
  current.lastStep = 0
  $("steps").replaceChildren()
  $("tab-change").hidden = false
  showTab("change")
  location.hash = id
  await refreshChange()
  stopWatching = every(2000, refreshChange)
}

async function refreshChange() {
  const c = await api("GET", `/api/changes/${current.change}?after=${current.lastStep}`)
  $("change-title").textContent = `Change ${c.id}: ${c.stage}`
  $("change-request").textContent = c.request
  const facts = $("change-facts")
  facts.replaceChildren()
  const fact = (k, v) => facts.append(el("dt", k), el("dd", v))
  fact("Confirmed by", `${c.confirmedBy}${through(c.acting)} at ${(c.confirmedAt ?? "").replace("T", " ").slice(0, 19)}`)
  const ended = c.endedAt ? new Date(c.endedAt) : new Date()
  const minutes = c.startedAt ? ((ended - new Date(c.startedAt)) / 60000).toFixed(1) : "0"
  fact("Time", `${minutes} min${c.limits ? ` of ${c.limits.minutes}` : ""}`)
  fact("Attempts", `${c.attempts}${c.limits ? ` of ${c.limits.attempts}` : ""}`)
  fact("Model usage", `${(c.usage.input + c.usage.output).toLocaleString()} tokens${c.limits ? ` of ${c.limits.tokens.toLocaleString()}` : ""}`)
  if (c.cancel) fact("Cancelled by", `${c.cancel.by}${through(c.cancel.acting)}`)
  const outcome = $("change-outcome")
  outcome.hidden = !c.outcome
  if (c.outcome) {
    outcome.className = `outcome ${c.outcome.result}`
    outcome.textContent = `${c.outcome.result}: ${c.outcome.reason}. Stage reached: ${c.outcome.stageReached}.` +
      (c.outcome.lastTried ? ` Last tried: ${c.outcome.lastTried}.` : "")
  }
  $("cancel").hidden = !!c.outcome || !!c.cancel
  const ol = $("steps")
  for (const s of c.steps) {
    ol.append(renderStep(s))
    current.lastStep = Math.max(current.lastStep, s.n)
  }
  if (c.outcome) { stopWatching?.(); loadInstance(); loadChanges() }
}

function renderStep(s) {
  const li = el("li", null, `step ${s.kind}`)
  const head = el("div")
  head.append(el("span", s.at.slice(11, 19) + " ", "muted small"), el("span", s.summary))
  if (s.link) { const a = el("a", " link"); a.href = s.link; a.target = "_blank"; a.rel = "noopener"; head.append(a) }
  li.append(head)
  const d = s.detail
  if (d && d.excerpt) li.append(el("pre", d.excerpt))
  if (d && d.steps) {
    const ol = el("ol", null, "check-steps")
    for (const x of d.steps) {
      const item = el("li", null, x.passed ? "pass" : "fail")
      item.append(el("div", x.request), el("div", `expected: ${x.expected}`, "muted"), el("div", `received: ${x.received}`, "muted"))
      if (x.reason) item.append(el("div", x.reason, "muted"))
      ol.append(item)
    }
    li.append(ol)
  }
  if (d && d.problems && d.problems.length) {
    const ul = el("ul")
    for (const p of d.problems) ul.append(el("li", p))
    li.append(ul)
  }
  return li
}

async function cancelChange() {
  if (!confirm("Cancel this change? The current step will finish; nothing further is changed or deployed.")) return
  try { await api("POST", `/api/changes/${current.change}/cancel`) } catch (err) { alert(err.message) }
  refreshChange()
}

window.addEventListener("unhandledrejection", (e) => console.error("forge page:", e.reason))

start().catch((err) => {
  if (err.message !== "signed out") {
    $("loading").replaceChildren(el("p", `Something went wrong: ${err.message}`))
  }
})
