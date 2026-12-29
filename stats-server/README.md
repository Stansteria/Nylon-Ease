# Nylon Ease 匿名安装统计（仅作者可看）

App 首次打开生成随机 UUID 存本地（不含任何个人信息/设备标识），
每天最多上报一次 `{id, appVersion, platform}` 到这里的 Worker。
统计结果只有持有密钥的作者能看，密钥不进代码、不进 APK。

## 部署（Cloudflare Worker + KV，免费额度足够）

```bash
cd stats-server
npm install -g wrangler        # 或 npx wrangler
wrangler login                 # 登录你自己的 Cloudflare 账号

# 1. 建 KV 命名空间，把返回的 id 填进 wrangler.toml
wrangler kv namespace create STATS

# 2. 设置查看统计的密钥（自己想一个长随机串，只存 Cloudflare）
wrangler secret put STATS_SECRET

# 3. 部署，记下返回的 https://nylon-ease-stats.<账号>.workers.dev
wrangler deploy
```

## 接入 App

把 `src/com/lzg/studentschedule/AnonymousStats.java` 里的
`ENDPOINT` 改成部署得到的地址加 `/ping`，例如
`https://nylon-ease-stats.<账号>.workers.dev/ping`，重新打包发版。
未配置（空字符串）时 App 静默不上报，不报错。

## 查看统计（只有你能看）

```bash
curl -H "Authorization: Bearer <你的STATS_SECRET>" \
  https://nylon-ease-stats.<账号>.workers.dev/stats
```

返回示例：

```json
{
  "totalDevices": 12,
  "activeToday": 5,
  "activeLast7Days": 9,
  "versions": { "0.18(beta)": 10, "0.17(beta)": 2 },
  "platforms": { "android": 12 },
  "generatedAt": "2026-12-25T00:00:00.000Z"
}
```

- `totalDevices`：按随机 UUID 去重的总设备（≈总安装量，卸载重装会变新 id）
- `activeToday` / `activeLast7Days`：今日 / 近 7 日打开过 App 的设备数（UTC 日期）
- 每日活跃标记 30 天后自动过期，KV 不会无限膨胀

## 接口

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/ping` | App 上报 `{id, appVersion, platform}`，id 必须是 UUID |
| POST | `/view` | 网页匿名浏览计数 `{standalone}`，仅限网页版域名；只计数不存身份/IP，主屏幕打开单独计 |
| GET | `/stats` | 需 `Authorization: Bearer <STATS_SECRET>`，返回汇总（含 `webViews` 总/今日/主屏幕打开数） |
