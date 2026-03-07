const state = {
  baseUrl: "",
  token: "",
  name: "",
  ws: null,
  connected: false,
  stayConnected: false,
  since: 0,
  messageIds: new Set(),
  fileIds: new Set(),
  objectUrls: new Map(),
  pollTimer: null,
  peersTimer: null,
  filesTimer: null,
  voiceRecorder: null,
  voiceChunks: [],
  voiceBlob: null,
};

const el = {
  status: document.getElementById("status"),
  baseUrl: document.getElementById("baseUrl"),
  token: document.getElementById("pairToken"),
  name: document.getElementById("deviceName"),
  connectBtn: document.getElementById("connectBtn"),
  disconnectBtn: document.getElementById("disconnectBtn"),
  target: document.getElementById("targetSelect"),
  refreshPeersBtn: document.getElementById("refreshPeersBtn"),
  messages: document.getElementById("messages"),
  messageInput: document.getElementById("messageInput"),
  sendBtn: document.getElementById("sendBtn"),
  pickFileBtn: document.getElementById("pickFileBtn"),
  pickPhotoBtn: document.getElementById("pickPhotoBtn"),
  pickCameraBtn: document.getElementById("pickCameraBtn"),
  recordVoiceBtn: document.getElementById("recordVoiceBtn"),
  fileInput: document.getElementById("fileInput"),
  photoInput: document.getElementById("photoInput"),
  cameraInput: document.getElementById("cameraInput"),
  voiceDraft: document.getElementById("voiceDraft"),
  voiceDraftAudio: document.getElementById("voiceDraftAudio"),
  voiceSendBtn: document.getElementById("voiceSendBtn"),
  voiceRetakeBtn: document.getElementById("voiceRetakeBtn"),
};

function randomId() {
  return (globalThis.crypto && crypto.randomUUID) ? crypto.randomUUID() : `${Date.now()}_${Math.random().toString(36).slice(2)}`;
}

function setStatus(online, text) {
  el.status.textContent = text;
  el.status.classList.toggle("online", online);
  el.status.classList.toggle("offline", !online);
}

function wsBaseFromHttp(baseUrl) {
  if (baseUrl.startsWith("https://")) return baseUrl.replace("https://", "wss://");
  return baseUrl.replace("http://", "ws://");
}

function withAuthHeaders(extra = {}) {
  return {
    "X-PAIR-TOKEN": state.token,
    ...extra,
  };
}

async function api(path, options = {}) {
  const url = `${state.baseUrl}${path}`;
  const headers = withAuthHeaders(options.headers || {});
  return fetch(url, { ...options, headers });
}

function appendTextMessage({ id, sender, message, outgoing, targetDevice, timestamp }) {
  if (!id || state.messageIds.has(id)) return;
  state.messageIds.add(id);

  const box = document.createElement("div");
  box.className = `msg ${outgoing ? "out" : "in"}`;

  const meta = document.createElement("div");
  meta.className = "meta";
  const time = new Date(timestamp || Date.now()).toLocaleTimeString();
  const target = outgoing && targetDevice ? ` -> ${targetDevice}` : "";
  meta.textContent = `${sender}${target} | ${time}`;

  const body = document.createElement("div");
  body.textContent = message || "";

  box.appendChild(meta);
  box.appendChild(body);
  el.messages.appendChild(box);
  el.messages.scrollTop = el.messages.scrollHeight;
}

async function fetchFileBlob(fileId) {
  if (state.objectUrls.has(fileId)) return state.objectUrls.get(fileId);
  const resp = await api(`/files/${encodeURIComponent(fileId)}`, {
    method: "GET",
    headers: { "X-DEVICE-NAME": state.name },
  });
  if (!resp.ok) throw new Error("file download failed");
  const blob = await resp.blob();
  const url = URL.createObjectURL(blob);
  state.objectUrls.set(fileId, url);
  return url;
}

async function appendFileMessage(meta, sender, targetDevice) {
  if (!meta?.id || state.fileIds.has(meta.id)) return;
  state.fileIds.add(meta.id);

  const outgoing = (sender || "") === state.name;
  const box = document.createElement("div");
  box.className = `msg ${outgoing ? "out" : "in"}`;

  const m = document.createElement("div");
  m.className = "meta";
  const time = new Date(meta.uploadedAt || Date.now()).toLocaleTimeString();
  const target = outgoing && targetDevice ? ` -> ${targetDevice}` : "";
  m.textContent = `${sender || "Peer"}${target} | ${time}`;
  box.appendChild(m);

  const title = document.createElement("div");
  title.textContent = `File: ${meta.fileName}`;
  box.appendChild(title);

  const actions = document.createElement("div");
  actions.className = "toolbar";

  const dl = document.createElement("button");
  dl.textContent = "Download";
  dl.className = "secondary";
  dl.onclick = async () => {
    try {
      const url = await fetchFileBlob(meta.id);
      const a = document.createElement("a");
      a.href = url;
      a.download = meta.fileName || "file";
      document.body.appendChild(a);
      a.click();
      a.remove();
    } catch (e) {
      alert("Unable to download file");
    }
  };
  actions.appendChild(dl);
  box.appendChild(actions);

  try {
    if ((meta.mimeType || "").startsWith("image/")) {
      const url = await fetchFileBlob(meta.id);
      const img = document.createElement("img");
      img.src = url;
      img.alt = meta.fileName || "image";
      box.appendChild(img);
    } else if ((meta.mimeType || "").startsWith("audio/")) {
      const url = await fetchFileBlob(meta.id);
      const audio = document.createElement("audio");
      audio.controls = true;
      audio.src = url;
      box.appendChild(audio);
    }
  } catch (e) {
    // keep message visible even if preview fails
  }

  el.messages.appendChild(box);
  el.messages.scrollTop = el.messages.scrollHeight;
}

async function refreshPeers() {
  try {
    const resp = await api("/peers");
    if (!resp.ok) throw new Error("peers failed");
    const peers = await resp.json();

    const current = el.target.value;
    el.target.innerHTML = "";
    const all = document.createElement("option");
    all.value = "";
    all.textContent = "All";
    el.target.appendChild(all);

    peers
      .map(p => p.deviceName)
      .filter(n => n && n !== state.name)
      .forEach(name => {
        const opt = document.createElement("option");
        opt.value = name;
        opt.textContent = name;
        el.target.appendChild(opt);
      });

    el.target.value = Array.from(el.target.options).some(o => o.value === current) ? current : "";
  } catch (e) {
    el.target.innerHTML = "<option value=''>All</option>";
  }
}

async function pollMessages() {
  try {
    const resp = await api(`/messages?since=${state.since}`, {
      headers: { "X-DEVICE-NAME": state.name },
    });
    if (!resp.ok) throw new Error("messages failed");
    const list = await resp.json();
    for (const env of list) {
      state.since = Math.max(state.since, env.timestamp || 0);
      handleEnvelope(env);
    }
  } catch (e) {
    setStatus(false, "Disconnected");
  }
}

async function pollFiles() {
  try {
    const resp = await api("/files", {
      headers: { "X-DEVICE-NAME": state.name },
    });
    if (!resp.ok) throw new Error("files failed");
    const list = await resp.json();
    list.sort((a, b) => (a.uploadedAt || 0) - (b.uploadedAt || 0));
    for (const f of list) {
      await appendFileMessage(f, f.uploadedBy, f.targetDevice || "");
    }
  } catch (e) {
    // ignore transient file polling issues
  }
}

function handleEnvelope(env) {
  if (!env || !env.type) return;
  if (env.type === "message") {
    appendTextMessage({
      id: env.id,
      sender: env.sender,
      message: env.message,
      outgoing: env.sender === state.name,
      targetDevice: env.targetDevice || "",
      timestamp: env.timestamp,
    });
  }
}

function startPolling() {
  stopPolling();
  state.pollTimer = setInterval(pollMessages, 1800);
  state.filesTimer = setInterval(pollFiles, 2600);
  state.peersTimer = setInterval(refreshPeers, 2500);
}

function stopPolling() {
  clearInterval(state.pollTimer);
  clearInterval(state.filesTimer);
  clearInterval(state.peersTimer);
  state.pollTimer = null;
  state.filesTimer = null;
  state.peersTimer = null;
}

function connectWs() {
  const wsUrl = `${wsBaseFromHttp(state.baseUrl)}/ws/chat?token=${encodeURIComponent(state.token)}&device=${encodeURIComponent(state.name)}`;
  state.ws = new WebSocket(wsUrl);

  state.ws.onopen = () => setStatus(true, "Connected");
  state.ws.onmessage = (event) => {
    try {
      const env = JSON.parse(event.data);
      state.since = Math.max(state.since, env.timestamp || 0);
      handleEnvelope(env);
    } catch (_) {
      // ignore invalid frame
    }
  };
  state.ws.onclose = () => {
    setStatus(false, "Disconnected");
    if (state.stayConnected) {
      setTimeout(() => {
        if (state.stayConnected) connectWs();
      }, 1600);
    }
  };
}

async function connect() {
  state.baseUrl = (el.baseUrl.value || "").trim().replace(/\/$/, "");
  state.token = (el.token.value || "").trim();
  state.name = (el.name.value || "").trim();

  if (!state.baseUrl || !state.token || !state.name) {
    alert("Enter host URL, token, and your name.");
    return;
  }

  try {
    const checkResp = await fetch(`${state.baseUrl}/join-check?device=${encodeURIComponent(state.name)}`, {
      headers: withAuthHeaders(),
    });

    if (!checkResp.ok) throw new Error("Join check failed");
    const check = await checkResp.json();
    if (!check.allowed) {
      alert(check.reason || "Host rejected join request");
      return;
    }

    state.stayConnected = true;
    state.connected = true;
    setStatus(true, "Connecting...");

    connectWs();
    await refreshPeers();
    await pollMessages();
    await pollFiles();
    startPolling();
  } catch (e) {
    setStatus(false, "Disconnected");
    alert("Unable to connect. Ensure same hotspot network.");
  }
}

function disconnect() {
  state.stayConnected = false;
  state.connected = false;
  stopPolling();
  if (state.ws) {
    try { state.ws.close(); } catch (_) {}
  }
  state.ws = null;
  setStatus(false, "Offline");
}

async function sendMessage() {
  const text = (el.messageInput.value || "").trim();
  if (!text) return;
  if (!state.connected) {
    alert("Connect first");
    return;
  }

  const envelope = {
    id: randomId(),
    type: "message",
    roomId: "main",
    sender: state.name,
    targetDevice: el.target.value || "",
    message: text,
    timestamp: Date.now(),
  };

  handleEnvelope(envelope);
  el.messageInput.value = "";

  try {
    if (state.ws && state.ws.readyState === WebSocket.OPEN) {
      state.ws.send(JSON.stringify(envelope));
    } else {
      await api("/messages", {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "X-DEVICE-NAME": state.name,
        },
        body: JSON.stringify(envelope),
      });
    }
  } catch (e) {
    alert("Send failed");
  }
}

async function uploadFile(file) {
  if (!file) return;
  if (!state.connected) {
    alert("Connect first");
    return;
  }

  const form = new FormData();
  form.append("sender", state.name);
  form.append("target", el.target.value || "");
  form.append("file", file, file.name || "upload.bin");

  const resp = await api("/upload", {
    method: "POST",
    headers: { "X-DEVICE-NAME": state.name },
    body: form,
  });

  if (!resp.ok) {
    alert("Upload failed");
    return;
  }

  await pollFiles();
}

async function startVoiceRecording() {
  if (!navigator.mediaDevices || !navigator.mediaDevices.getUserMedia) {
    alert("Voice recording is not supported in this browser");
    return;
  }

  if (state.voiceRecorder) {
    state.voiceRecorder.stop();
    return;
  }

  try {
    const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
    const recorder = new MediaRecorder(stream);
    state.voiceChunks = [];

    recorder.ondataavailable = (event) => {
      if (event.data && event.data.size > 0) state.voiceChunks.push(event.data);
    };

    recorder.onstop = () => {
      stream.getTracks().forEach(t => t.stop());
      state.voiceRecorder = null;
      el.recordVoiceBtn.textContent = "Record voice";

      if (!state.voiceChunks.length) return;
      state.voiceBlob = new Blob(state.voiceChunks, { type: recorder.mimeType || "audio/webm" });
      const url = URL.createObjectURL(state.voiceBlob);
      el.voiceDraftAudio.src = url;
      el.voiceDraft.classList.remove("hidden");
    };

    state.voiceRecorder = recorder;
    recorder.start();
    el.recordVoiceBtn.textContent = "Stop recording";
  } catch (e) {
    alert("Microphone permission denied or unavailable");
  }
}

function retakeVoice() {
  state.voiceBlob = null;
  el.voiceDraftAudio.removeAttribute("src");
  el.voiceDraft.classList.add("hidden");
}

async function sendVoiceDraft() {
  if (!state.voiceBlob) return;
  const file = new File([state.voiceBlob], `voice_${Date.now()}.webm`, { type: state.voiceBlob.type || "audio/webm" });
  await uploadFile(file);
  retakeVoice();
}

function bindEvents() {
  el.baseUrl.value = location.origin;
  el.connectBtn.onclick = connect;
  el.disconnectBtn.onclick = disconnect;
  el.refreshPeersBtn.onclick = refreshPeers;
  el.sendBtn.onclick = sendMessage;
  el.messageInput.addEventListener("keydown", (e) => {
    if (e.key === "Enter") sendMessage();
  });

  el.pickFileBtn.onclick = () => el.fileInput.click();
  el.pickPhotoBtn.onclick = () => el.photoInput.click();
  el.pickCameraBtn.onclick = () => el.cameraInput.click();

  el.fileInput.onchange = async () => {
    const file = el.fileInput.files && el.fileInput.files[0];
    await uploadFile(file);
    el.fileInput.value = "";
  };
  el.photoInput.onchange = async () => {
    const file = el.photoInput.files && el.photoInput.files[0];
    await uploadFile(file);
    el.photoInput.value = "";
  };
  el.cameraInput.onchange = async () => {
    const file = el.cameraInput.files && el.cameraInput.files[0];
    await uploadFile(file);
    el.cameraInput.value = "";
  };

  el.recordVoiceBtn.onclick = startVoiceRecording;
  el.voiceRetakeBtn.onclick = retakeVoice;
  el.voiceSendBtn.onclick = sendVoiceDraft;
}

bindEvents();
setStatus(false, "Offline");
