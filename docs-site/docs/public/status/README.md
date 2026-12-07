# 服务状态页 /status

在线：<https://www.aivapp.cn/status/>（英文：<https://www.aivapp.cn/status/en/>）

纯静态页 + 一个聚合接口，没有构建步骤，目录内容直接就是部署产物源：
`docs-site/docs/public/status/` 原样落到站点根 `/status/`。

## 文件

| 文件 | 线上位置 | 说明 |
|---|---|---|
| `index.html` | `/status/index.html` | 中文页 |
| `en/index.html` | `/status/en/index.html` | 英文页（同一套 CSS/JS，按 `<html lang>` 切换文案） |
| `status.css` | `/status/status.css` | 与官网/下载页同一套设计令牌（暖纸底、墨色按钮、衬线标题、暗色模式） |
| `status.js` | `/status/status.js` | 拉 `/api/status` 渲染页面，双语取自 `data-*`/`name_en` 字段 |
| `status.php` | `/status/status.php` | 聚合接口实现（读 SQLite） |
| `probe.sh` | `/opt/aiverse-status/probe.sh` | 探测脚本，crontab 每 6 小时跑一次 |

## 数据

- SQLite：`/opt/aiverse-status/status.db`，表 `checks(id, ts, ok, code, ms, err)`，保留 30 天
- 监控对象：官网首页、接口服务（api.aivapp.cn）、GitCode 下载仓库（gitcode.com/aiverse/aiverse/releases）、GitHub 代理
- 聚合规则：30 格 × 1 天 = 30 天（每 6 小时探测 1 次，每天 4 个采样）；格内全失败=中断，成功率 <98%=降级，否则正常；无采样=暂无数据
- 事件：连续失败按 20 分钟间隔合并成一次事件，15 天内展示

## nginx（关键两条）

```nginx
location = /api/status {          # 必须精确匹配，抢在 /api/ → Go 的反代前面
    include fastcgi_params;
    fastcgi_pass unix:/run/php/php8.2-fpm.sock;
    fastcgi_param SCRIPT_FILENAME /var/www/html/aiverse/status/status.php;
    add_header Cache-Control "no-store" always;
}
location = /status { return 301 /status/; }
```

crontab：

```
0 */6 * * * /opt/aiverse-status/probe.sh >> /var/log/aiverse-status.log 2>&1
```
