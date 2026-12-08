(() => {
  'use strict';

  const HOME_PATH = '/data/data/com.termux/files/home';
  const FS_STORAGE_KEY = 'termux_web_fs_v1';
  const HIST_STORAGE_KEY = 'termux_web_hist_v1';
  const MAX_TERMINAL_LINES = 400;

  // DOM references
  const statusDot = document.getElementById('status-dot');
  const modeBadge = document.getElementById('mode-badge');
  const loaderForm = document.getElementById('loader-form');
  const linkInput = document.getElementById('link-input');
  const btnPaste = document.getElementById('btn-paste');
  const linkCard = document.getElementById('link-card');
  const linkTypeTag = document.getElementById('link-type-tag');
  const linkTargetText = document.getElementById('link-target-text');
  const commandPreview = document.getElementById('command-preview');
  const scriptPreview = document.getElementById('script-preview');
  const btnCloseCard = document.getElementById('btn-close-card');
  const btnRunBrowser = document.getElementById('btn-run-browser');
  const btnCopyCmd = document.getElementById('btn-copy-cmd');
  const btnOpenTermux = document.getElementById('btn-open-termux');
  const btnInspectScript = document.getElementById('btn-inspect-script');
  const btnShare = document.getElementById('btn-share');
  const btnHost = document.getElementById('btn-host');
  const hostModal = document.getElementById('host-modal');
  const btnCloseModal = document.getElementById('btn-close-modal');
  const terminalWrap = document.getElementById('terminal-wrap');
  const terminalOutput = document.getElementById('terminal-output');
  const promptForm = document.getElementById('prompt-form');
  const promptLabel = document.getElementById('prompt-label');
  const cmdInput = document.getElementById('cmd-input');
  const keyCtrl = document.getElementById('key-ctrl');
  const keyAlt = document.getElementById('key-alt');
  const btnJumpLatest = document.getElementById('btn-jump-latest');

  // Shell State
  let cwd = HOME_PATH;
  let fs = loadFS();
  let cmdHistory = loadHistory();
  let histIndex = cmdHistory.length;
  let installedPkgs = new Set(['bash', 'coreutils', 'curl', 'git']);
  let envVars = {
    HOME: HOME_PATH,
    PREFIX: '/data/data/com.termux/files/usr',
    SHELL: '/data/data/com.termux/files/usr/bin/bash',
    TERM: 'xterm-256color',
    USER: 'u0_a100'
  };

  // Sticky modifiers
  let ctrlActive = false;
  let altActive = false;

  // Remote ttyd WebSocket state
  let remoteSocket = null;
  let remoteConnected = false;
  let remoteLineBuffer = '';

  // Active loaded link state
  let activeLoaded = null;

  function defaultFS() {
    return {
      '/': { type: 'dir' },
      '/data': { type: 'dir' },
      '/data/data': { type: 'dir' },
      '/data/data/com.termux': { type: 'dir' },
      '/data/data/com.termux/files': { type: 'dir' },
      '/data/data/com.termux/files/home': { type: 'dir' },
      '/data/data/com.termux/files/home/downloads': { type: 'dir' },
      '/data/data/com.termux/files/home/README.txt': {
        type: 'file',
        content:
          'Welcome to Termux Web Loader!\n' +
          'This lightweight browser shell runs locally with zero server required.\n' +
          'Paste any GitHub/script URL or wss:// ttyd link in the loader bar above.\n'
      }
    };
  }

  function loadFS() {
    try {
      const raw = localStorage.getItem(FS_STORAGE_KEY);
      if (raw) {
        const parsed = JSON.parse(raw);
        if (parsed && parsed[HOME_PATH]) return parsed;
      }
    } catch (_) {
      // Ignore storage errors and use fresh filesystem
    }
    return defaultFS();
  }

  function saveFS() {
    try {
      localStorage.setItem(FS_STORAGE_KEY, JSON.stringify(fs));
    } catch (_) {
      // Ignore quota errors
    }
  }

  function loadHistory() {
    try {
      const raw = localStorage.getItem(HIST_STORAGE_KEY);
      if (raw) {
        const parsed = JSON.parse(raw);
        if (Array.isArray(parsed)) return parsed.slice(-100);
      }
    } catch (_) {
      // Ignore
    }
    return [];
  }

  function saveHistory() {
    try {
      localStorage.setItem(HIST_STORAGE_KEY, JSON.stringify(cmdHistory.slice(-100)));
    } catch (_) {
      // Ignore
    }
  }

  function isNearBottom() {
    return terminalWrap.scrollHeight - terminalWrap.scrollTop - terminalWrap.clientHeight < 80;
  }

  function updateJumpButton() {
    if (btnJumpLatest) btnJumpLatest.classList.toggle('hidden', isNearBottom());
  }

  function printLine(text, cls = '') {
    const stickToBottom = isNearBottom();
    const div = document.createElement('div');
    div.className = 'line' + (cls ? ' ' + cls : '');
    div.textContent = text;
    terminalOutput.appendChild(div);
    while (terminalOutput.childElementCount > MAX_TERMINAL_LINES) {
      terminalOutput.removeChild(terminalOutput.firstElementChild);
    }
    if (stickToBottom) terminalWrap.scrollTop = terminalWrap.scrollHeight;
    updateJumpButton();
  }

  function printBanner() {
    printLine('Termux Web Loader v1.0 (Lightweight Mobile Shell)', 'ok');
    printLine('Type "help" for commands, or paste any Termux/GitHub/ttyd link above.', 'muted');
    printLine('Note: Native Android binaries require connecting a real Termux ttyd link.', 'muted');
    printLine('');
  }

  function formatPromptPath(path) {
    if (path === HOME_PATH) return '~';
    if (path.startsWith(HOME_PATH + '/')) {
      return '~' + path.slice(HOME_PATH.length);
    }
    return path;
  }

  function updatePrompt() {
    if (remoteConnected) {
      promptLabel.textContent = 'ttyd>';
      modeBadge.textContent = 'REMOTE TTYD';
      modeBadge.classList.add('remote');
      statusDot.classList.add('live');
    } else {
      promptLabel.textContent = `${formatPromptPath(cwd)} $`;
      modeBadge.textContent = 'LOCAL SHELL';
      modeBadge.classList.remove('remote');
      statusDot.classList.remove('live');
    }
  }

  function resolvePath(inputPath, base = cwd) {
    if (!inputPath || inputPath === '~') return HOME_PATH;
    let p = inputPath;
    if (p.startsWith('~/')) {
      p = HOME_PATH + p.slice(1);
    } else if (!p.startsWith('/')) {
      p = (base === '/' ? '' : base) + '/' + p;
    }
    const parts = p.split('/').filter(Boolean);
    const stack = [];
    for (const part of parts) {
      if (part === '.') continue;
      if (part === '..') {
        stack.pop();
      } else {
        stack.push(part);
      }
    }
    return '/' + stack.join('/');
  }

  function listChildren(dirPath) {
    const prefix = dirPath === '/' ? '/' : dirPath + '/';
    const items = [];
    for (const key of Object.keys(fs)) {
      if (key === dirPath) continue;
      if (!key.startsWith(prefix)) continue;
      const rest = key.slice(prefix.length);
      if (!rest.includes('/')) {
        items.push({ name: rest, path: key, node: fs[key] });
      }
    }
    items.sort((a, b) => a.name.localeCompare(b.name));
    return items;
  }

  function ensureParentDir(filePath) {
    const idx = filePath.lastIndexOf('/');
    const parent = idx <= 0 ? '/' : filePath.slice(0, idx);
    return Boolean(fs[parent] && fs[parent].type === 'dir');
  }

  function tokenize(line) {
    const tokens = [];
    let current = '';
    let quote = null;
    for (let i = 0; i < line.length; i++) {
      const ch = line[i];
      if (quote) {
        if (ch === quote) {
          quote = null;
        } else if (ch === '\\' && quote === '"' && i + 1 < line.length) {
          current += line[++i];
        } else {
          current += ch;
        }
      } else if (ch === '"' || ch === "'") {
        quote = ch;
      } else if (/\s/.test(ch)) {
        if (current.length) {
          tokens.push(current);
          current = '';
        }
      } else {
        current += ch;
      }
    }
    if (current.length) tokens.push(current);
    return tokens;
  }

  function expandVars(str) {
    return str.replace(/\$([A-Za-z_][A-Za-z0-9_]*)/g, (_, k) =>
      Object.prototype.hasOwnProperty.call(envVars, k) ? envVars[k] : ''
    );
  }

  // Link classification & conversion
  function classifyInput(raw) {
    const input = raw.trim();
    if (!input) return null;

    if (/^wss?:\/\//i.test(input)) {
      return {
        kind: 'TTYD_WS',
        label: 'REMOTE TERMINAL (WS)',
        raw: input,
        wsUrl: input,
        termuxCmd: `# Remote WebSocket terminal:\n# ${input}`
      };
    }

    // Check GitHub URLs
    const ghBlob = input.match(/^https?:\/\/github\.com\/([^/]+)\/([^/]+)\/blob\/([^/]+)\/(.+)$/i);
    if (ghBlob) {
      const [, owner, repo, branch, filePath] = ghBlob;
      const rawUrl = `https://raw.githubusercontent.com/${owner}/${repo}/${branch}/${filePath}`;
      const isPy = /\.py$/i.test(filePath);
      const termuxCmd = isPy
        ? `curl -fsSL "${rawUrl}" -o "${filePath.split('/').pop()}" && python3 "${filePath.split('/').pop()}"`
        : `curl -fsSL "${rawUrl}" | bash`;
      return {
        kind: 'SCRIPT_URL',
        label: 'GITHUB SCRIPT',
        raw: input,
        fetchUrl: rawUrl,
        filename: filePath.split('/').pop(),
        termuxCmd
      };
    }

    const ghRepo = input.match(/^https?:\/\/github\.com\/([^/]+)\/([^/#?]+)(?:\/.*)?$/i);
    if (ghRepo) {
      const owner = ghRepo[1];
      const repo = ghRepo[2].replace(/\.git$/i, '');
      return {
        kind: 'GITHUB_REPO',
        label: 'GITHUB REPO',
        raw: input,
        owner,
        repo,
        repoUrl: `https://github.com/${owner}/${repo}.git`,
        termuxCmd: `pkg install -y git && git clone https://github.com/${owner}/${repo}.git && cd ${repo}`
      };
    }

    if (/^https?:\/\/.+/i.test(input)) {
      const isLikelyTtyd = /trycloudflare\.com|ngrok|localhost:\d+|:\d{4,5}\/?$/i.test(input) && !/\.(sh|py|txt|json)$/i.test(input);
      if (isLikelyTtyd) {
        const wsUrl = input.replace(/^http/i, 'ws').replace(/\/+$/, '') + '/ws';
        return {
          kind: 'TTYD_HTTP',
          label: 'REMOTE TTYD URL',
          raw: input,
          wsUrl,
          termuxCmd: `# Live ttyd endpoint:\n# ${input}`
        };
      }
      const name = input.split('/').pop().split('?')[0] || 'script.sh';
      return {
        kind: 'SCRIPT_URL',
        label: 'SCRIPT / URL',
        raw: input,
        fetchUrl: input,
        filename: name,
        termuxCmd: `curl -fsSL "${input}" | bash`
      };
    }

    return {
      kind: 'COMMAND',
      label: 'TERMUX COMMAND',
      raw: input,
      termuxCmd: input
    };
  }

  function buildTermuxIntentUrl(commandText) {
    // Android intent launcher targeting com.termux (opens app cleanly with Play Store/F-Droid fallback)
    const encoded = encodeURIComponent(commandText);
    return `intent://#Intent;scheme=termux;package=com.termux;S.termux_cmd=${encoded};end`;
  }

  function showLinkCard(info) {
    activeLoaded = info;
    linkTypeTag.textContent = info.label;
    linkTargetText.textContent = info.raw;
    commandPreview.textContent = info.termuxCmd;
    btnOpenTermux.href = buildTermuxIntentUrl(info.termuxCmd);
    scriptPreview.classList.add('hidden');
    scriptPreview.textContent = '';

    if (info.kind === 'SCRIPT_URL') {
      btnInspectScript.classList.remove('hidden');
      btnRunBrowser.textContent = 'Run in Web Shell';
    } else if (info.kind === 'TTYD_WS' || info.kind === 'TTYD_HTTP') {
      btnInspectScript.classList.add('hidden');
      btnRunBrowser.textContent = 'Connect Terminal';
    } else if (info.kind === 'GITHUB_REPO') {
      btnInspectScript.classList.add('hidden');
      btnRunBrowser.textContent = 'Clone in Web Shell';
    } else {
      btnInspectScript.classList.add('hidden');
      btnRunBrowser.textContent = 'Run in Web Shell';
    }

    linkCard.classList.remove('hidden');
  }

  async function inspectLoadedScript() {
    if (!activeLoaded || !activeLoaded.fetchUrl) return;
    scriptPreview.classList.remove('hidden');
    scriptPreview.textContent = 'Fetching script preview...';
    try {
      const res = await fetch(activeLoaded.fetchUrl);
      if (!res.ok) throw new Error(`HTTP ${res.status}`);
      const text = await res.text();
      scriptPreview.textContent = text.slice(0, 8000) + (text.length > 8000 ? '\n... (truncated)' : '');
    } catch (err) {
      scriptPreview.textContent = `Could not fetch directly (${err.message}). CORS may block this host.`;
    }
  }

  async function runLoadedItem() {
    if (!activeLoaded) return;
    const item = activeLoaded;
    if (item.kind === 'TTYD_WS' || item.kind === 'TTYD_HTTP') {
      connectTtyd(item.wsUrl);
      return;
    }
    if (item.kind === 'GITHUB_REPO') {
      await executeCommand(`git clone ${item.repoUrl}`);
      return;
    }
    if (item.kind === 'SCRIPT_URL') {
      await executeCommand(`curl -sL "${item.fetchUrl}" -o "${item.filename}"`);
      if (fs[resolvePath(item.filename)]) {
        await executeCommand(`sh "${item.filename}"`);
      }
      return;
    }
    await executeCommand(item.raw);
  }

  // Remote ttyd WebSocket Client
  function connectTtyd(wsUrl) {
    disconnectTtyd(true);
    printLine(`Connecting to remote ttyd: ${wsUrl} ...`, 'info');
    statusDot.classList.add('busy');

    try {
      const ws = new WebSocket(wsUrl, ['tty']);
      ws.binaryType = 'arraybuffer';
      remoteSocket = ws;

      const encoder = new TextEncoder();
      const decoder = new TextDecoder();

      ws.onopen = () => {
        statusDot.classList.remove('busy');
        remoteConnected = true;
        updatePrompt();
        const cols = Math.max(40, Math.floor(terminalWrap.clientWidth / 8));
        const rows = Math.max(16, Math.floor(terminalWrap.clientHeight / 20));
        const initMsg = JSON.stringify({ AuthToken: '', columns: cols, rows });
        ws.send(encoder.encode(initMsg));
        printLine('Connected to live remote Termux (ttyd). Type "disconnect" locally or use Ctrl+D to exit.', 'ok');
      };

      ws.onmessage = (event) => {
        let text = '';
        if (typeof event.data === 'string') {
          text = event.data;
        } else {
          text = decoder.decode(new Uint8Array(event.data));
        }
        if (!text) return;

        const msgType = text[0];
        const payload = text.slice(1);
        if (msgType === '0') {
          // Strip basic ANSI escapes for clean mobile line log rendering
          const clean = payload.replace(/\x1b\[[0-9;?]*[A-Za-z]/g, '').replace(/\r/g, '');
          remoteLineBuffer += clean;
          const lines = remoteLineBuffer.split('\n');
          remoteLineBuffer = lines.pop();
          for (const l of lines) {
            printLine(l);
          }
        } else if (msgType === '1') {
          document.title = payload || 'Termux Web Loader';
        }
      };

      ws.onerror = () => {
        statusDot.classList.remove('busy');
        printLine('WebSocket error: Verify the ttyd URL supports wss:// and WebSocket upgrades.', 'err');
      };

      ws.onclose = () => {
        statusDot.classList.remove('busy');
        if (remoteConnected) {
          printLine('Remote ttyd session closed.', 'warn');
        }
        remoteConnected = false;
        remoteSocket = null;
        updatePrompt();
      };
    } catch (err) {
      statusDot.classList.remove('busy');
      printLine(`Failed to connect: ${err.message}`, 'err');
    }
  }

  function disconnectTtyd(silent = false) {
    if (remoteSocket) {
      try {
        remoteSocket.close();
      } catch (_) {
        // Ignore
      }
      remoteSocket = null;
    }
    if (remoteConnected && !silent) {
      printLine('Disconnected from remote ttyd.', 'warn');
    }
    remoteConnected = false;
    updatePrompt();
  }

  function sendToRemote(dataStr) {
    if (!remoteSocket || remoteSocket.readyState !== WebSocket.OPEN) return;
    const encoder = new TextEncoder();
    remoteSocket.send(encoder.encode('0' + dataStr));
  }

  // Built-in Lightweight Shell Execution
  async function executeCommand(rawLine, fromScript = false) {
    const trimmed = rawLine.trim();
    if (!trimmed) return;

    if (remoteConnected && !fromScript) {
      if (trimmed === 'disconnect') {
        disconnectTtyd();
        return;
      }
      printLine(`ttyd> ${trimmed}`, 'cmd');
      sendToRemote(trimmed + '\r');
      return;
    }

    if (!fromScript) {
      printLine(`${formatPromptPath(cwd)} $ ${trimmed}`, 'cmd');
      cmdHistory.push(trimmed);
      histIndex = cmdHistory.length;
      saveHistory();
    }

    // Handle && chaining sequentially
    if (trimmed.includes('&&')) {
      const parts = trimmed.split('&&');
      for (const part of parts) {
        const ok = await executeSingleCommand(part.trim());
        if (!ok) break;
      }
      return;
    }

    await executeSingleCommand(trimmed);
  }

  async function executeSingleCommand(line) {
    if (!line || line.startsWith('#')) return true;

    // Output redirection (> or >>)
    let redirectMode = null;
    let redirectFile = null;
    const redirMatch = line.match(/^(.*?)\s*(>>?)\s*([^\s]+)\s*$/);
    let commandPart = line;
    if (redirMatch && !/["']/.test(redirMatch[3])) {
      commandPart = redirMatch[1].trim();
      redirectMode = redirMatch[2];
      redirectFile = resolvePath(expandVars(redirMatch[3]));
    }

    const tokens = tokenize(commandPart).map(expandVars);
    if (!tokens.length) return true;

    const cmd = tokens[0];
    const args = tokens.slice(1);
    const outLines = [];
    const emit = (txt, cls = '') => {
      if (redirectFile) {
        outLines.push(txt);
      } else {
        printLine(txt, cls);
      }
    };

    let success = true;

    switch (cmd) {
      case 'help':
        emit('Built-in Browser Shell Commands:', 'info');
        emit('  ls, cd, pwd, mkdir, touch, cat, echo, rm, mv, cp');
        emit('  curl [-o file] <url>     Fetch URL (CORS-enabled)');
        emit('  git clone <github-url>   Clone GitHub repo files into virtual FS');
        emit('  sh <file>                Run basic commands from virtual script');
        emit('  pkg / apt <subcmd>       Simulate Termux package helper');
        emit('  connect <wss://...>      Connect to real Android Termux via ttyd');
        emit('  disconnect               Close active remote ttyd session');
        emit('  uname, whoami, id, date, env, export, history, clear, about');
        break;

      case 'about':
        emit('Termux Web Loader runs a lightweight POSIX-like virtual shell in-browser.', 'info');
        emit('For full native Android Termux (Python, Node, Nmap, C compilers), connect a ttyd link via "Connect Real Termux".', 'muted');
        break;

      case 'clear':
        terminalOutput.innerHTML = '';
        break;

      case 'pwd':
        emit(cwd);
        break;

      case 'whoami':
        emit(envVars.USER);
        break;

      case 'id':
        emit(`uid=10100(${envVars.USER}) gid=10100(${envVars.USER}) groups=10100(${envVars.USER}),3003(inet)`);
        break;

      case 'uname':
        emit(
          args.includes('-a')
            ? 'Linux localhost 5.15.0-browser-wasm #1 SMP PREEMPT WebAssembly aarch64 Android'
            : 'Linux'
        );
        break;

      case 'date':
        emit(new Date().toString());
        break;

      case 'env':
        for (const [k, v] of Object.entries(envVars)) {
          emit(`${k}=${v}`);
        }
        break;

      case 'export':
        for (const a of args) {
          const eq = a.indexOf('=');
          if (eq > 0) {
            envVars[a.slice(0, eq)] = a.slice(eq + 1);
          }
        }
        break;

      case 'history':
        cmdHistory.forEach((h, i) => emit(`${String(i + 1).padStart(4, ' ')}  ${h}`));
        break;

      case 'echo':
        emit(args.join(' '));
        break;

      case 'cd': {
        const target = resolvePath(args[0] || '~');
        if (!fs[target]) {
          emit(`bash: cd: ${args[0]}: No such file or directory`, 'err');
          success = false;
        } else if (fs[target].type !== 'dir') {
          emit(`bash: cd: ${args[0]}: Not a directory`, 'err');
          success = false;
        } else {
          cwd = target;
          updatePrompt();
        }
        break;
      }

      case 'ls': {
        const flags = args.filter((a) => a.startsWith('-')).join('');
        const targetArg = args.find((a) => !a.startsWith('-'));
        const target = resolvePath(targetArg || cwd);
        const node = fs[target];
        if (!node) {
          emit(`ls: cannot access '${targetArg}': No such file or directory`, 'err');
          success = false;
        } else if (node.type === 'file') {
          emit(targetArg || target.split('/').pop());
        } else {
          const items = listChildren(target);
          if (flags.includes('l')) {
            if (flags.includes('a')) {
              emit('drwxr-xr-x  2 u0_a100 u0_a100   4096 .');
              emit('drwxr-xr-x  2 u0_a100 u0_a100   4096 ..');
            }
            for (const it of items) {
              const perm = it.node.type === 'dir' ? 'drwxr-xr-x' : '-rw-r--r--';
              const size = it.node.type === 'dir' ? 4096 : (it.node.content || '').length;
              emit(`${perm}  1 u0_a100 u0_a100 ${String(size).padStart(6, ' ')} ${it.name}${it.node.type === 'dir' ? '/' : ''}`);
            }
          } else {
            const names = items.map((it) => (it.node.type === 'dir' ? `${it.name}/` : it.name));
            if (names.length) emit(names.join('  '));
          }
        }
        break;
      }

      case 'mkdir': {
        const pFlag = args.includes('-p');
        const dirs = args.filter((a) => !a.startsWith('-'));
        for (const d of dirs) {
          const target = resolvePath(d);
          if (fs[target]) {
            if (!pFlag) {
              emit(`mkdir: cannot create directory '${d}': File exists`, 'err');
              success = false;
            }
            continue;
          }
          if (pFlag) {
            const parts = target.split('/').filter(Boolean);
            let cur = '';
            for (const part of parts) {
              cur += '/' + part;
              if (!fs[cur]) fs[cur] = { type: 'dir' };
            }
          } else if (ensureParentDir(target)) {
            fs[target] = { type: 'dir' };
          } else {
            emit(`mkdir: cannot create directory '${d}': No such file or directory`, 'err');
            success = false;
          }
        }
        saveFS();
        break;
      }

      case 'touch': {
        const files = args.filter((a) => !a.startsWith('-'));
        for (const f of files) {
          const target = resolvePath(f);
          if (!ensureParentDir(target)) {
            emit(`touch: cannot touch '${f}': No such file or directory`, 'err');
            success = false;
          } else if (!fs[target]) {
            fs[target] = { type: 'file', content: '' };
          }
        }
        saveFS();
        break;
      }

      case 'cat': {
        if (!args.length) {
          emit('usage: cat <file>', 'warn');
          success = false;
          break;
        }
        for (const f of args) {
          const target = resolvePath(f);
          const node = fs[target];
          if (!node) {
            emit(`cat: ${f}: No such file or directory`, 'err');
            success = false;
          } else if (node.type === 'dir') {
            emit(`cat: ${f}: Is a directory`, 'err');
            success = false;
          } else {
            const content = node.content || '';
            content.split('\n').forEach((l) => emit(l));
          }
        }
        break;
      }

      case 'rm': {
        const recursive = args.some((a) => a.startsWith('-') && (a.includes('r') || a.includes('R')));
        const force = args.some((a) => a.startsWith('-') && a.includes('f'));
        const targets = args.filter((a) => !a.startsWith('-'));
        for (const t of targets) {
          const target = resolvePath(t);
          if (target === '/' || target === HOME_PATH) {
            emit(`rm: refusing to remove '${t}'`, 'err');
            success = false;
            continue;
          }
          if (!fs[target]) {
            if (!force) {
              emit(`rm: cannot remove '${t}': No such file or directory`, 'err');
              success = false;
            }
            continue;
          }
          if (fs[target].type === 'dir') {
            const children = listChildren(target);
            if (children.length && !recursive) {
              emit(`rm: cannot remove '${t}': Is a directory`, 'err');
              success = false;
              continue;
            }
            const prefix = target + '/';
            for (const key of Object.keys(fs)) {
              if (key === target || key.startsWith(prefix)) {
                delete fs[key];
              }
            }
          } else {
            delete fs[target];
          }
        }
        saveFS();
        break;
      }

      case 'cp':
      case 'mv': {
        if (args.length < 2) {
          emit(`usage: ${cmd} <source> <dest>`, 'warn');
          success = false;
          break;
        }
        const src = resolvePath(args[0]);
        let dst = resolvePath(args[1]);
        if (!fs[src]) {
          emit(`${cmd}: cannot stat '${args[0]}': No such file or directory`, 'err');
          success = false;
          break;
        }
        if (fs[dst] && fs[dst].type === 'dir') {
          dst = resolvePath(src.split('/').pop(), dst);
        }
        if (!ensureParentDir(dst)) {
          emit(`${cmd}: cannot create '${args[1]}': No such directory`, 'err');
          success = false;
          break;
        }
        if (fs[src].type === 'file') {
          fs[dst] = { type: 'file', content: fs[src].content };
          if (cmd === 'mv') delete fs[src];
          saveFS();
        } else {
          emit(`${cmd}: directory copy/move not supported in mini-shell yet`, 'warn');
          success = false;
        }
        break;
      }

      case 'curl': {
        let outFile = null;
        let url = null;
        for (let i = 0; i < args.length; i++) {
          if (args[i] === '-o' && i + 1 < args.length) {
            outFile = args[++i];
          } else if (!args[i].startsWith('-')) {
            url = args[i];
          }
        }
        if (!url) {
          emit('usage: curl [-sL] [-o file] <url>', 'warn');
          success = false;
          break;
        }
        try {
          statusDot.classList.add('busy');
          const res = await fetch(url);
          if (!res.ok) throw new Error(`HTTP ${res.status}`);
          const body = await res.text();
          if (outFile) {
            const dest = resolvePath(outFile);
            if (!ensureParentDir(dest)) {
              emit(`curl: parent directory missing for '${outFile}'`, 'err');
              success = false;
            } else {
              fs[dest] = { type: 'file', content: body };
              saveFS();
              emit(`Saved ${body.length} bytes to ${outFile}`, 'ok');
            }
          } else {
            body.split('\n').slice(0, 120).forEach((l) => emit(l));
          }
        } catch (err) {
          emit(`curl: failed (${err.message}). Note: browser CORS blocks cross-origin servers without CORS headers.`, 'err');
          success = false;
        } finally {
          statusDot.classList.remove('busy');
        }
        break;
      }

      case 'git': {
        if (args[0] === 'clone' && args[1]) {
          const match = args[1].match(/github\.com\/([^/]+)\/([^/#?]+)/i);
          if (!match) {
            emit('git clone: please pass a valid https://github.com/owner/repo URL.', 'err');
            success = false;
            break;
          }
          const owner = match[1];
          const repo = match[2].replace(/\.git$/i, '');
          const repoDir = resolvePath(repo);
          emit(`Cloning '${owner}/${repo}' via GitHub API...`, 'info');
          try {
            statusDot.classList.add('busy');
            const res = await fetch(`https://api.github.com/repos/${owner}/${repo}/contents`);
            if (!res.ok) throw new Error(`GitHub API HTTP ${res.status}`);
            const entries = await res.json();
            if (!Array.isArray(entries)) throw new Error('Unexpected API response');
            fs[repoDir] = { type: 'dir' };
            let fetchedFiles = 0;
            for (const entry of entries) {
              const target = resolvePath(entry.name, repoDir);
              if (entry.type === 'dir') {
                fs[target] = { type: 'dir' };
              } else if (entry.type === 'file') {
                let content = `[Remote file: ${entry.download_url || entry.html_url}]`;
                if (entry.download_url && entry.size <= 32768 && fetchedFiles < 6) {
                  try {
                    const fRes = await fetch(entry.download_url);
                    if (fRes.ok) {
                      content = await fRes.text();
                      fetchedFiles++;
                    }
                  } catch (_) {
                    // Fallback to pointer text
                  }
                }
                fs[target] = { type: 'file', content };
              }
            }
            saveFS();
            emit(`Cloned ${entries.length} top-level entries into ${formatPromptPath(repoDir)}/`, 'ok');
          } catch (err) {
            emit(`git clone failed: ${err.message}`, 'err');
            success = false;
          } finally {
            statusDot.classList.remove('busy');
          }
        } else {
          emit('Supported in browser shell: git clone <github-url>', 'warn');
        }
        break;
      }

      case 'sh':
      case 'bash': {
        if (!args[0]) {
          emit(`usage: ${cmd} <script.sh>`, 'warn');
          success = false;
          break;
        }
        const target = resolvePath(args[0]);
        const node = fs[target];
        if (!node || node.type !== 'file') {
          emit(`${cmd}: ${args[0]}: No such file`, 'err');
          success = false;
          break;
        }
        emit(`Running ${args[0]} in browser shell...`, 'info');
        const lines = (node.content || '').split('\n');
        for (const scriptLine of lines) {
          const clean = scriptLine.trim();
          if (!clean || clean.startsWith('#') || clean.startsWith('set ')) continue;
          await executeCommand(clean, true);
        }
        break;
      }

      case 'pkg':
      case 'apt': {
        const sub = args[0];
        if (sub === 'update' || sub === 'upgrade') {
          emit('Hit:1 https://packages.termux.dev/apt/termux-main stable InRelease', 'muted');
          emit('All simulated browser packages are up to date.', 'ok');
        } else if (sub === 'install') {
          const pkgs = args.slice(1).filter((a) => !a.startsWith('-'));
          if (!pkgs.length) {
            emit(`usage: ${cmd} install <pkg>`, 'warn');
            success = false;
          } else {
            pkgs.forEach((p) => installedPkgs.add(p));
            emit(`Marked [${pkgs.join(', ')}] in browser profile.`, 'ok');
            emit('Note: Native ELF binaries require a real Android Termux ttyd connection.', 'muted');
          }
        } else if (sub === 'list-installed') {
          emit(Array.from(installedPkgs).join('\n'));
        } else {
          emit(`usage: ${cmd} <update|upgrade|install|list-installed>`, 'warn');
        }
        break;
      }

      case 'connect':
        if (!args[0]) {
          emit('usage: connect <wss://your-ttyd-url/ws>', 'warn');
          success = false;
        } else {
          const wsUrl = args[0].replace(/^http/i, 'ws');
          connectTtyd(wsUrl);
        }
        break;

      case 'disconnect':
        disconnectTtyd();
        break;

      default:
        emit(`bash: ${cmd}: command not available in browser mini-shell.`, 'err');
        emit('Tip: Connect a real Termux ttyd link or run "help" to see built-in commands.', 'muted');
        success = false;
    }

    if (redirectFile && outLines.length) {
      if (!ensureParentDir(redirectFile)) {
        printLine(`bash: ${redirectFile}: No such file or directory`, 'err');
        return false;
      }
      const text = outLines.join('\n') + '\n';
      if (redirectMode === '>>' && fs[redirectFile] && fs[redirectFile].type === 'file') {
        fs[redirectFile].content += text;
      } else {
        fs[redirectFile] = { type: 'file', content: text };
      }
      saveFS();
    }

    return success;
  }

  // Event Handlers
  if (btnPaste) {
    btnPaste.addEventListener('click', async () => {
      try {
        const text = await navigator.clipboard.readText();
        if (text) {
          linkInput.value = text.trim();
          const info = classifyInput(linkInput.value);
          if (info) showLinkCard(info);
        }
      } catch (_) {
        linkInput.focus();
      }
    });
  }

  loaderForm.addEventListener('submit', (e) => {
    e.preventDefault();
    const info = classifyInput(linkInput.value);
    if (!info) return;
    showLinkCard(info);
  });

  document.querySelectorAll('.chip').forEach((chip) => {
    chip.addEventListener('click', () => {
      const sample = chip.getAttribute('data-sample') || '';
      if (/^https?:\/\//i.test(sample)) {
        linkInput.value = sample;
        showLinkCard(classifyInput(sample));
      } else {
        executeCommand(sample);
      }
    });
  });

  btnCloseCard.addEventListener('click', () => linkCard.classList.add('hidden'));
  btnInspectScript.addEventListener('click', inspectLoadedScript);
  btnRunBrowser.addEventListener('click', runLoadedItem);

  btnCopyCmd.addEventListener('click', async () => {
    if (!activeLoaded) return;
    try {
      await navigator.clipboard.writeText(activeLoaded.termuxCmd);
      btnCopyCmd.textContent = 'Copied!';
      setTimeout(() => {
        btnCopyCmd.textContent = 'Copy Command';
      }, 1500);
    } catch (_) {
      printLine('Clipboard unavailable; copy manually from preview box.', 'warn');
    }
  });

  btnShare.addEventListener('click', async () => {
    const val = linkInput.value.trim();
    const shareUrl = val
      ? `${location.origin}${location.pathname}?link=${encodeURIComponent(val)}`
      : location.href;
    if (navigator.share) {
      try {
        await navigator.share({ title: 'Termux Web Loader', url: shareUrl });
        return;
      } catch (_) {
        // Fallback to clipboard
      }
    }
    try {
      await navigator.clipboard.writeText(shareUrl);
      btnShare.textContent = 'Copied URL';
      setTimeout(() => {
        btnShare.textContent = 'Share';
      }, 1500);
    } catch (_) {
      printLine(`Share URL: ${shareUrl}`, 'info');
    }
  });

  let lastFocusedBeforeModal = null;
  function openModal() {
    lastFocusedBeforeModal = document.activeElement;
    hostModal.classList.remove('hidden');
    btnCloseModal.focus();
  }
  function closeModal() {
    hostModal.classList.add('hidden');
    if (lastFocusedBeforeModal && lastFocusedBeforeModal.focus) {
      lastFocusedBeforeModal.focus();
    }
  }
  btnHost.addEventListener('click', openModal);
  btnCloseModal.addEventListener('click', closeModal);
  hostModal.addEventListener('click', (e) => {
    if (e.target === hostModal) closeModal();
  });
  document.addEventListener('keydown', (e) => {
    if (e.key === 'Escape' && !hostModal.classList.contains('hidden')) closeModal();
  });

  terminalWrap.addEventListener('click', () => cmdInput.focus());
  terminalWrap.addEventListener('scroll', updateJumpButton);
  if (btnJumpLatest) {
    btnJumpLatest.addEventListener('click', () => {
      terminalWrap.scrollTop = terminalWrap.scrollHeight;
      updateJumpButton();
      cmdInput.focus();
    });
  }

  promptForm.addEventListener('submit', async (e) => {
    e.preventDefault();
    const val = cmdInput.value;
    cmdInput.value = '';
    await executeCommand(val);
    cmdInput.focus();
  });

  cmdInput.addEventListener('keydown', (e) => {
    if (ctrlActive && e.key.length === 1) {
      e.preventDefault();
      handleCtrlCombo(e.key);
      return;
    }
    if (e.key === 'ArrowUp') {
      e.preventDefault();
      navigateHistory(-1);
    } else if (e.key === 'ArrowDown') {
      e.preventDefault();
      navigateHistory(1);
    } else if (e.key === 'Tab') {
      e.preventDefault();
      handleTabComplete();
    }
  });

  function navigateHistory(delta) {
    if (remoteConnected) {
      sendToRemote(delta < 0 ? '\x1b[A' : '\x1b[B');
      return;
    }
    if (!cmdHistory.length) return;
    histIndex = Math.max(0, Math.min(cmdHistory.length, histIndex + delta));
    cmdInput.value = histIndex < cmdHistory.length ? cmdHistory[histIndex] : '';
  }

  function handleTabComplete() {
    if (remoteConnected) {
      sendToRemote('\t');
      return;
    }
    const val = cmdInput.value;
    const parts = val.split(/\s+/);
    const last = parts[parts.length - 1] || '';
    const builtins = ['help', 'clear', 'ls', 'cd', 'pwd', 'mkdir', 'touch', 'cat', 'echo', 'rm', 'mv', 'cp', 'curl', 'git', 'sh', 'pkg', 'connect', 'disconnect', 'about'];
    if (parts.length <= 1) {
      const hit = builtins.find((b) => b.startsWith(last));
      if (hit) cmdInput.value = hit + ' ';
      return;
    }
    const children = listChildren(cwd).map((c) => c.name + (c.node.type === 'dir' ? '/' : ''));
    const hit = children.find((name) => name.startsWith(last));
    if (hit) {
      parts[parts.length - 1] = hit;
      cmdInput.value = parts.join(' ');
    }
  }

  function handleCtrlCombo(key) {
    const lower = key.toLowerCase();
    ctrlActive = false;
    keyCtrl.classList.remove('active');
    if (remoteConnected) {
      const code = lower.charCodeAt(0) - 96;
      if (code >= 1 && code <= 26) {
        sendToRemote(String.fromCharCode(code));
      }
      return;
    }
    if (lower === 'c') {
      printLine(`${formatPromptPath(cwd)} $ ${cmdInput.value}^C`, 'muted');
      cmdInput.value = '';
    } else if (lower === 'l') {
      terminalOutput.innerHTML = '';
    }
  }

  // Extra Keys Bar Handling
  document.querySelectorAll('.xkey').forEach((btn) => {
    btn.addEventListener('click', () => {
      const key = btn.getAttribute('data-key');
      if (key === 'CTRL') {
        ctrlActive = !ctrlActive;
        keyCtrl.classList.toggle('active', ctrlActive);
        cmdInput.focus();
        return;
      }
      if (key === 'ALT') {
        altActive = !altActive;
        keyAlt.classList.toggle('active', altActive);
        cmdInput.focus();
        return;
      }

      if (remoteConnected) {
        const map = {
          ESC: '\x1b',
          '/': '/',
          '-': '-',
          HOME: '\x1b[H',
          UP: '\x1b[A',
          END: '\x1b[F',
          PGUP: '\x1b[5~',
          TAB: '\t',
          LEFT: '\x1b[D',
          DOWN: '\x1b[B',
          RIGHT: '\x1b[C',
          PGDN: '\x1b[6~'
        };
        if (map[key]) sendToRemote(map[key]);
        cmdInput.focus();
        return;
      }

      if (key === '/' || key === '-') {
        cmdInput.value += key;
      } else if (key === 'UP') {
        navigateHistory(-1);
      } else if (key === 'DOWN') {
        navigateHistory(1);
      } else if (key === 'TAB') {
        handleTabComplete();
      } else if (key === 'ESC') {
        cmdInput.value = '';
      } else if (key === 'HOME') {
        cmdInput.setSelectionRange(0, 0);
      } else if (key === 'END') {
        const len = cmdInput.value.length;
        cmdInput.setSelectionRange(len, len);
      } else if (key === 'LEFT') {
        const pos = Math.max(0, (cmdInput.selectionStart || 0) - 1);
        cmdInput.setSelectionRange(pos, pos);
      } else if (key === 'RIGHT') {
        const pos = Math.min(cmdInput.value.length, (cmdInput.selectionStart || 0) + 1);
        cmdInput.setSelectionRange(pos, pos);
      } else if (key === 'PGUP') {
        terminalWrap.scrollTop = Math.max(0, terminalWrap.scrollTop - 160);
      } else if (key === 'PGDN') {
        terminalWrap.scrollTop += 160;
      }
      cmdInput.focus();
    });
  });

  // Boot & check URL parameters (?link= / ?url= / ?run= / ?ws=)
  printBanner();
  updatePrompt();

  const params = new URLSearchParams(location.search);
  const initialLink = params.get('link') || params.get('url') || params.get('ws') || params.get('run');
  if (initialLink) {
    linkInput.value = initialLink;
    const info = classifyInput(initialLink);
    if (info) {
      showLinkCard(info);
      if (params.get('autorun') === '1') {
        runLoadedItem();
      }
    }
  }
})();
