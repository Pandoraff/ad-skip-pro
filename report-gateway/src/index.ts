/**
 * AdSkip Pro 免费无感错误收集网关（Cloudflare Workers + D1 + 可选同步 GitHub Issues）
 *
 * 特性：
 * 1. 原生写入 Cloudflare D1 (SQLite)，零外部依赖、永久免费大额度；
 * 2. 同类 (kind, packageName, ruleId) 自动聚合计数（hit_count）与更新最新样本，不刷屏；
 * 3. 自带极简 Web 排查看板（GET /?key=<ADMIN_KEY>），支持按类型/App 筛选和标记已解决；
 * 4. 可选同步 GitHub Issues（只要配置了 GITHUB_TOKEN + GITHUB_OWNER + GITHUB_REPO 自动同步创建/追加评论）。
 */

export interface Env {
  DB?: D1Database;
  UPDATES_KV?: KVNamespace;
  REPORT_SECRET?: string;
  ADMIN_KEY?: string;
  GITHUB_OWNER?: string;
  GITHUB_REPO?: string;
  GITHUB_TOKEN?: string;
}

interface ReportPayload {
  kind: "false-positive" | "action-failed" | "missed-ad";
  title: string;
  packageName: string;
  moduleId?: string;
  ruleId?: string;
  body: string;
  labels?: string[];
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    if (request.method === "OPTIONS") {
      return new Response(null, { status: 204, headers: corsHeaders() });
    }
    const url = new URL(request.url);

    if (url.pathname === "/health") {
      return json(
        {
          ok: true,
          d1: Boolean(env.DB),
          githubSync: Boolean(env.GITHUB_TOKEN && env.GITHUB_OWNER && env.GITHUB_REPO),
          updater: Boolean(env.GITHUB_OWNER && env.GITHUB_REPO),
        },
        200,
      );
    }

    // 软件内更新：获取最新 GitHub Release 元信息（Edge 缓存 120s，免客户端直连 GitHub 限流）
    if (request.method === "GET" && url.pathname === "/api/latest") {
      return handleLatestRelease(request, env, url.origin);
    }

    // 软件内更新：流式代理最新 APK 下载（优先 Cloudflare KV 边缘直连，否则回源 GitHub Release）
    if (request.method === "GET" && url.pathname === "/api/download") {
      return handleDownloadApk(env, url.searchParams.get("tag") || "", url.searchParams.get("src") || "");
    }

    // 管理看板 HTML & JSON 查询（需带 ?key=<ADMIN_KEY 或 REPORT_SECRET>）
    if (request.method === "GET" && (url.pathname === "/" || url.pathname === "/api/reports")) {
      const adminSecret = (env.ADMIN_KEY || env.REPORT_SECRET || "").trim();
      const providedKey = (url.searchParams.get("key") || request.headers.get("X-Admin-Key") || "").trim();
      if (adminSecret && providedKey !== adminSecret) {
        return new Response("Unauthorized: append ?key=<your-key> to view dashboard.", { status: 401 });
      }
      if (!env.DB) {
        return json({ error: "D1 database binding (DB) not configured" }, 500);
      }
      await ensureSchema(env.DB);
      const kind = url.searchParams.get("kind") || "";
      const pkg = url.searchParams.get("pkg") || "";
      const rows = await queryReports(env.DB, kind, pkg);
      if (url.pathname === "/api/reports") {
        return json({ count: rows.length, items: rows }, 200);
      }
      return new Response(renderDashboardHtml(rows, providedKey, kind, pkg), {
        status: 200,
        headers: { "Content-Type": "text/html; charset=utf-8" },
      });
    }

    // 标记某条上报为已解决
    if (request.method === "POST" && url.pathname === "/api/resolve") {
      const adminSecret = (env.ADMIN_KEY || env.REPORT_SECRET || "").trim();
      const providedKey = (url.searchParams.get("key") || request.headers.get("X-Admin-Key") || "").trim();
      if (adminSecret && providedKey !== adminSecret) {
        return json({ error: "Unauthorized" }, 401);
      }
      if (!env.DB) return json({ error: "No DB" }, 500);
      const body: any = await request.json().catch(() => ({}));
      const id = Number(body.id || 0);
      const resolved = body.resolved ? 1 : 0;
      if (id > 0) {
        await env.DB.prepare("UPDATE reports SET resolved = ? WHERE id = ?").bind(resolved, id).run();
      }
      return json({ ok: true }, 200);
    }

    // 客户端上报入口
    if (request.method !== "POST" || (url.pathname !== "/report" && url.pathname !== "/")) {
      return json({ error: "Not Found" }, 404);
    }

    if (env.REPORT_SECRET && env.REPORT_SECRET.trim().length > 0) {
      const provided = request.headers.get("X-Report-Key")?.trim() ?? "";
      if (provided !== env.REPORT_SECRET.trim()) {
        return json({ error: "Invalid X-Report-Key" }, 401);
      }
    }

    const rawText = await request.text();
    if (rawText.length > 64 * 1024) {
      return json({ error: "Payload too large (max 64KB)" }, 413);
    }

    let payload: ReportPayload;
    try {
      payload = JSON.parse(rawText);
    } catch {
      return json({ error: "Invalid JSON" }, 400);
    }

    if (!payload.title || !payload.body || !payload.packageName) {
      return json({ error: "Missing required fields: title, body, packageName" }, 400);
    }

    const safeKind: ReportPayload["kind"] =
      payload.kind === "false-positive" || payload.kind === "action-failed"
        ? payload.kind
        : "missed-ad";
    const safePkg = String(payload.packageName).slice(0, 100);
    const safeMod = String(payload.moduleId || "UNKNOWN").slice(0, 48);
    const safeRule = String(payload.ruleId || "unknown").slice(0, 64);
    const safeTitle = String(payload.title).slice(0, 160);
    const safeBody = String(payload.body).slice(0, 32 * 1024);
    const dedupKey = `${safeKind}|${safePkg}|${safeRule}`;
    const now = Date.now();

    let reportId: number | null = null;
    let deduplicated = false;
    let issueUrl = "";
    let issueNumber: number | null = null;

    // 1) 写入 Cloudflare D1（按 dedup_key 自动归并聚合）
    if (env.DB) {
      await ensureSchema(env.DB);
      const existing: any = await env.DB.prepare(
        "SELECT id, hit_count, github_issue_number, github_issue_url FROM reports WHERE dedup_key = ? AND resolved = 0 LIMIT 1",
      )
        .bind(dedupKey)
        .first();

      if (existing && safeRule !== "connectivity_check") {
        reportId = Number(existing.id);
        deduplicated = true;
        issueNumber = existing.github_issue_number ? Number(existing.github_issue_number) : null;
        issueUrl = existing.github_issue_url || "";
        await env.DB.prepare(
          "UPDATE reports SET hit_count = hit_count + 1, latest_body = ?, updated_at = ? WHERE id = ?",
        )
          .bind(safeBody, now, reportId)
          .run();
      } else {
        const res = await env.DB.prepare(
          `INSERT INTO reports (dedup_key, kind, package_name, module_id, rule_id, title, latest_body, hit_count, resolved, created_at, updated_at)
           VALUES (?, ?, ?, ?, ?, ?, ?, 1, 0, ?, ?)`,
        )
          .bind(dedupKey, safeKind, safePkg, safeMod, safeRule, safeTitle, safeBody, now, now)
          .run();
        reportId = Number(res.meta?.last_row_id || 0);
      }
    }

    // 2) 若已配置 GitHub Token，可选同步到 GitHub Issues
    if (env.GITHUB_TOKEN && env.GITHUB_OWNER && env.GITHUB_REPO) {
      const ghRes = await syncToGitHub(env, {
        kind: safeKind,
        title: safeTitle,
        packageName: safePkg,
        ruleId: safeRule,
        body: safeBody,
        labels: payload.labels ?? [safeKind, `pkg:${safePkg}`],
        existingIssueNumber: issueNumber,
      });
      if (ghRes) {
        issueNumber = ghRes.number;
        issueUrl = ghRes.html_url;
        if (env.DB && reportId) {
          await env.DB.prepare("UPDATE reports SET github_issue_number = ?, github_issue_url = ? WHERE id = ?")
            .bind(issueNumber, issueUrl, reportId)
            .run();
        }
      }
    }

    return json(
      {
        ok: true,
        reportId,
        issueNumber: issueNumber ?? reportId,
        issueUrl: issueUrl || `${url.origin}/`,
        deduplicated,
      },
      deduplicated ? 200 : 201,
    );
  },
};

async function ensureSchema(db: D1Database): Promise<void> {
  await db
    .prepare(
      "CREATE TABLE IF NOT EXISTS reports (id INTEGER PRIMARY KEY AUTOINCREMENT, dedup_key TEXT NOT NULL, kind TEXT NOT NULL, package_name TEXT NOT NULL, module_id TEXT NOT NULL, rule_id TEXT NOT NULL, title TEXT NOT NULL, latest_body TEXT NOT NULL, hit_count INTEGER NOT NULL DEFAULT 1, resolved INTEGER NOT NULL DEFAULT 0, github_issue_number INTEGER, github_issue_url TEXT, created_at INTEGER NOT NULL, updated_at INTEGER NOT NULL)",
    )
    .run();
  await db
    .prepare("CREATE INDEX IF NOT EXISTS idx_reports_dedup ON reports(dedup_key, resolved)")
    .run();
  await db
    .prepare("CREATE INDEX IF NOT EXISTS idx_reports_updated ON reports(updated_at DESC)")
    .run();
}

async function queryReports(db: D1Database, kind: string, pkg: string): Promise<any[]> {
  let sql = "SELECT * FROM reports WHERE 1=1";
  const binds: any[] = [];
  if (kind) {
    sql += " AND kind = ?";
    binds.push(kind);
  }
  if (pkg) {
    sql += " AND package_name LIKE ?";
    binds.push(`%${pkg}%`);
  }
  sql += " ORDER BY resolved ASC, updated_at DESC LIMIT 100";
  const res = await db.prepare(sql).bind(...binds).all();
  return res.results || [];
}

async function syncToGitHub(
  env: Env,
  info: {
    kind: string;
    title: string;
    packageName: string;
    ruleId: string;
    body: string;
    labels: string[];
    existingIssueNumber: number | null;
  },
): Promise<{ number: number; html_url: string } | null> {
  const headers = {
    Authorization: `Bearer ${env.GITHUB_TOKEN}`,
    Accept: "application/vnd.github+json",
    "User-Agent": "adskip-report-gateway/1.1",
    "Content-Type": "application/json",
  };
  const dedupTag = `<!-- adskip-dedup:${info.kind}|${info.packageName}|${info.ruleId} -->`;
  const fullBody = `${info.body}\n\n${dedupTag}`;
  const labels = Array.from(new Set(info.labels.map((s) => String(s).slice(0, 50)).filter(Boolean))).slice(0, 6);

  try {
    if (info.existingIssueNumber) {
      const cRes = await fetch(
        `https://api.github.com/repos/${env.GITHUB_OWNER}/${env.GITHUB_REPO}/issues/${info.existingIssueNumber}/comments`,
        {
          method: "POST",
          headers,
          body: JSON.stringify({ body: `### 新增同类上报归并\n\n${fullBody}` }),
        },
      );
      if (cRes.ok) {
        return {
          number: info.existingIssueNumber,
          html_url: `https://github.com/${env.GITHUB_OWNER}/${env.GITHUB_REPO}/issues/${info.existingIssueNumber}`,
        };
      }
    }
    const res = await fetch(`https://api.github.com/repos/${env.GITHUB_OWNER}/${env.GITHUB_REPO}/issues`, {
      method: "POST",
      headers,
      body: JSON.stringify({ title: info.title, body: fullBody, labels }),
    });
    if (!res.ok) return null;
    const data: any = await res.json();
    return { number: data.number, html_url: data.html_url };
  } catch {
    return null;
  }
}

function escapeHtml(s: string): string {
  return String(s || "")
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

function renderDashboardHtml(rows: any[], key: string, kind: string, pkg: string): string {
  const cards = rows
    .map((r) => {
      const badgeColor =
        r.kind === "action-failed" ? "#d32f2f" : r.kind === "false-positive" ? "#ed6c02" : "#1565c0";
      const timeStr = new Date(Number(r.updated_at)).toISOString().replace("T", " ").slice(0, 19);
      return `<div class="card ${r.resolved ? "resolved" : ""}">
        <div class="row">
          <span class="badge" style="background:${badgeColor}">${escapeHtml(r.kind)}</span>
          <strong>${escapeHtml(r.title)}</strong>
          <span class="meta">命中 ${r.hit_count} 次 · ${timeStr} UTC</span>
        </div>
        <div class="meta">pkg: <code>${escapeHtml(r.package_name)}</code> · rule: <code>${escapeHtml(r.module_id)}/${escapeHtml(r.rule_id)}</code>
          ${r.github_issue_url ? ` · <a href="${escapeHtml(r.github_issue_url)}" target="_blank">GitHub #${r.github_issue_number}</a>` : ""}
          · <button onclick="toggleResolve(${r.id}, ${r.resolved ? 0 : 1})">${r.resolved ? "重新打开" : "标记已解决"}</button>
        </div>
        <details><summary>查看脱敏诊断详情</summary><pre>${escapeHtml(r.latest_body)}</pre></details>
      </div>`;
    })
    .join("\n");

  return `<!doctype html>
<html lang="zh-CN"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>净跃 AdSkip Pro 错误收集看板</title>
<style>
  body{font-family:system-ui,-apple-system,sans-serif;max-width:960px;margin:24px auto;padding:0 16px;background:#f7f8fa;color:#222}
  h1{font-size:20px;margin-bottom:12px}
  .bar{display:flex;gap:8px;flex-wrap:wrap;margin-bottom:16px}
  .bar a,.bar input,.bar button{padding:6px 10px;border-radius:6px;border:1px solid #d0d7de;background:#fff;text-decoration:none;color:#222;font-size:13px}
  .card{background:#fff;border:1px solid #e1e4e8;border-radius:10px;padding:12px 14px;margin-bottom:10px}
  .card.resolved{opacity:0.55}
  .row{display:flex;gap:8px;align-items:center;flex-wrap:wrap;margin-bottom:6px}
  .badge{color:#fff;font-size:12px;padding:2px 8px;border-radius:999px}
  .meta{font-size:12px;color:#57606a}
  pre{background:#f6f8fa;padding:10px;border-radius:6px;overflow:auto;font-size:12px;white-space:pre-wrap}
  button{cursor:pointer}
</style></head><body>
<h1>净跃 AdSkip Pro · 问题收集看板 (${rows.length})</h1>
<div class="bar">
  <a href="/?key=${encodeURIComponent(key)}">全部</a>
  <a href="/?key=${encodeURIComponent(key)}&kind=action-failed">操作未成功</a>
  <a href="/?key=${encodeURIComponent(key)}&kind=false-positive">误识别</a>
  <a href="/?key=${encodeURIComponent(key)}&kind=missed-ad">漏识别</a>
  <form method="GET" style="display:flex;gap:6px">
    <input type="hidden" name="key" value="${escapeHtml(key)}">
    <input type="hidden" name="kind" value="${escapeHtml(kind)}">
    <input name="pkg" placeholder="按包名筛选..." value="${escapeHtml(pkg)}">
    <button type="submit">筛选</button>
  </form>
</div>
${cards || "<p class='meta'>暂无上报记录。</p>"}
<script>
async function toggleResolve(id, resolved){
  await fetch('/api/resolve?key=${encodeURIComponent(key)}', {method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({id,resolved})});
  location.reload();
}
</script></body></html>`;
}

function corsHeaders(): HeadersInit {
  return {
    "Access-Control-Allow-Origin": "*",
    "Access-Control-Allow-Methods": "POST, GET, OPTIONS",
    "Access-Control-Allow-Headers": "Content-Type, X-Report-Key, X-Admin-Key",
  };
}

function json(data: unknown, status: number): Response {
  return new Response(JSON.stringify(data), {
    status,
    headers: { "Content-Type": "application/json; charset=utf-8", ...corsHeaders() },
  });
}

function githubApiHeaders(env: Env): HeadersInit {
  const h: Record<string, string> = {
    Accept: "application/vnd.github+json",
    "User-Agent": "mitiaotiao-gateway/1.4",
  };
  if (env.GITHUB_TOKEN && env.GITHUB_TOKEN.trim().length > 0) {
    h.Authorization = `Bearer ${env.GITHUB_TOKEN.trim()}`;
  }
  return h;
}

function parseVersionCodeFromTag(tag: string): number {
  const m = String(tag || "").trim().match(/v?(\d+)\.(\d+)(?:\.(\d+))?/i);
  if (!m) return 0;
  const major = Number(m[1] || 0);
  const minor = Number(m[2] || 0);
  const patch = Number(m[3] || 0);
  return major * 10000 + minor * 100 + patch;
}

async function fetchReleaseJson(env: Env, tag: string): Promise<any | null> {
  const owner = env.GITHUB_OWNER || "Pandoraff";
  const repo = env.GITHUB_REPO || "ad-skip-pro";
  const endpoint = tag
    ? `https://api.github.com/repos/${owner}/${repo}/releases/tags/${encodeURIComponent(tag)}`
    : `https://api.github.com/repos/${owner}/${repo}/releases/latest`;
  const res = await fetch(endpoint, { headers: githubApiHeaders(env) });
  if (!res.ok) return null;
  return res.json();
}

async function handleLatestRelease(request: Request, env: Env, origin: string): Promise<Response> {
  const cache = caches.default;
  const cacheKey = new Request(`${origin}/api/latest?v=2`, { method: "GET" });
  const cached = await cache.match(cacheKey);
  if (cached) return cached;

  try {
    // 1) 读取 Cloudflare KV 发布的最新元数据（若存在）
    let kvPayload: any = null;
    if (env.UPDATES_KV) {
      const rawMeta = await env.UPDATES_KV.get("latest_meta");
      if (rawMeta) {
        const parsed = JSON.parse(rawMeta);
        if (parsed && Number(parsed.versionCode) > 0) {
          const tag = String(parsed.tagName || `v${parsed.versionName}`);
          kvPayload = {
            ok: true,
            versionCode: Number(parsed.versionCode),
            versionName: String(parsed.versionName || tag.replace(/^v/i, "")),
            tagName: tag,
            changelog: String(parsed.changelog || "常规体验优化与问题修复").trim(),
            sizeBytes: Number(parsed.sizeBytes || 0),
            sha256: String(parsed.sha256 || "").toLowerCase(),
            publishedAt: String(parsed.publishedAt || ""),
            downloadUrl: `${origin}/api/download?src=kv&tag=${encodeURIComponent(tag)}`,
            releaseUrl: String(parsed.releaseUrl || ""),
          };
        }
      }
    }

    // 2) 读取 GitHub Release 最新版本（若存在）
    let ghPayload: any = null;
    const rel = await fetchReleaseJson(env, "");
    if (rel) {
      const assets: any[] = Array.isArray(rel.assets) ? rel.assets : [];
      const apkAsset =
        assets.find((a) => typeof a?.name === "string" && a.name.toLowerCase().endsWith(".apk")) || null;
      if (apkAsset) {
        const manifestAsset =
          assets.find((a) => typeof a?.name === "string" && a.name.toLowerCase() === "version.json") || null;

        let manifestData: any = null;
        if (manifestAsset && manifestAsset.url) {
          const mRes = await fetch(manifestAsset.url, {
            headers: { ...githubApiHeaders(env), Accept: "application/octet-stream" },
          });
          if (mRes.ok) {
            manifestData = await mRes.json().catch(() => null);
          }
        }

        const tagName = String(rel.tag_name || "");
        const versionName = String(manifestData?.versionName || tagName.replace(/^v/i, "") || "");
        const versionCode = Number(manifestData?.versionCode || parseVersionCodeFromTag(tagName));
        const rawDigest = typeof apkAsset?.digest === "string" ? apkAsset.digest : "";
        const digestSha256 = rawDigest.toLowerCase().startsWith("sha256:") ? rawDigest.slice(7).trim() : "";
        ghPayload = {
          ok: true,
          versionCode,
          versionName,
          tagName,
          changelog: String(manifestData?.changelog || rel.body || "常规体验优化与问题修复").trim(),
          sizeBytes: Number(manifestData?.sizeBytes || apkAsset?.size || 0),
          sha256: String(manifestData?.sha256 || digestSha256 || "").toLowerCase(),
          publishedAt: String(rel.published_at || ""),
          downloadUrl: `${origin}/api/download?tag=${encodeURIComponent(tagName)}`,
          releaseUrl: String(rel.html_url || ""),
        };
      }
    }

    // 3) 取 versionCode 更高的版本返回
    let chosen: any = null;
    if (kvPayload && ghPayload) {
      chosen = kvPayload.versionCode >= ghPayload.versionCode ? kvPayload : ghPayload;
    } else {
      chosen = kvPayload || ghPayload;
    }

    if (!chosen) {
      return json({ ok: false, error: "暂无已发布的更新版本" }, 404);
    }

    const resp = new Response(JSON.stringify(chosen), {
      status: 200,
      headers: {
        "Content-Type": "application/json; charset=utf-8",
        "Cache-Control": "public, max-age=30",
        ...corsHeaders(),
      },
    });
    await cache.put(cacheKey, resp.clone());
    return resp;
  } catch (err: any) {
    return json({ ok: false, error: err?.message || "检查更新失败" }, 502);
  }
}

async function handleDownloadApk(env: Env, tag: string, src: string): Promise<Response> {
  try {
    // 优先尝试 Cloudflare KV 边缘直连分发（国内免跳转、稳定高速）
    if (env.UPDATES_KV && (src === "kv" || !tag.trim())) {
      const rawMeta = await env.UPDATES_KV.get("latest_meta");
      const meta = rawMeta ? JSON.parse(rawMeta) : null;
      const key = (meta && meta.apkKey) ? String(meta.apkKey) : "latest_apk";
      const matchTag = !tag.trim() || !meta?.tagName || meta.tagName === tag.trim();
      if (matchTag) {
        const apkStream = await env.UPDATES_KV.get(key, { type: "stream" });
        if (apkStream) {
          const headers = new Headers();
          headers.set("Content-Type", "application/vnd.android.package-archive");
          const safeName = String(meta?.apkFile || "mitiaotiao-latest.apk").replace(/[^a-zA-Z0-9._-]/g, "_");
          headers.set("Content-Disposition", `attachment; filename="${safeName}"`);
          if (meta?.sizeBytes) headers.set("Content-Length", String(meta.sizeBytes));
          headers.set("Cache-Control", "public, max-age=600");
          return new Response(apkStream, { status: 200, headers });
        }
      }
    }

    // 回源 GitHub Release APK 附件
    const rel = await fetchReleaseJson(env, tag.trim());
    if (!rel) return json({ ok: false, error: "未找到对应版本" }, 404);
    const assets: any[] = Array.isArray(rel.assets) ? rel.assets : [];
    const apkAsset =
      assets.find((a) => typeof a?.name === "string" && a.name.toLowerCase().endsWith(".apk")) || null;
    if (!apkAsset || !apkAsset.url) {
      return json({ ok: false, error: "该版本尚未上传 APK 附件" }, 404);
    }

    const upstream = await fetch(apkAsset.url, {
      headers: {
        ...githubApiHeaders(env),
        Accept: "application/octet-stream",
      },
      redirect: "follow",
    });
    if (!upstream.ok || !upstream.body) {
      return json({ ok: false, error: `拉取安装包失败 (HTTP ${upstream.status})` }, 502);
    }

    const headers = new Headers();
    headers.set("Content-Type", "application/vnd.android.package-archive");
    const safeName = String(apkAsset.name || "mitiaotiao-latest.apk").replace(/[^a-zA-Z0-9._-]/g, "_");
    headers.set("Content-Disposition", `attachment; filename="${safeName}"`);
    const len = upstream.headers.get("content-length") || (apkAsset.size ? String(apkAsset.size) : "");
    if (len) headers.set("Content-Length", len);
    headers.set("Cache-Control", "public, max-age=600");
    return new Response(upstream.body, { status: 200, headers });
  } catch (err: any) {
    return json({ ok: false, error: err?.message || "下载代理异常" }, 502);
  }
}
