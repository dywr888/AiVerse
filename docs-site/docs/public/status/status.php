<?php
/**
 * status.php — AiVerse 服务状态页数据接口。
 * GET /api/status
 * 数据来自本机 SQLite（/opt/aiverse-status/status.db），由 probe.sh 每 6 小时写入一次。
 * 监控四个入口：官网首页 / 接口服务 / GitCode 下载仓库 / GitHub 代理。
 * 对外只暴露聚合结果，不暴露原始探测日志与内部地址。
 */

declare(strict_types=1);

header('Content-Type: application/json; charset=utf-8');
header('Cache-Control: no-store');
header('Access-Control-Allow-Origin: https://www.aivapp.cn');

const DB_PATH   = '/opt/aiverse-status/status.db';
const CELL_SEC  = 86400;    // 1 天一格
const CELLS     = 30;       // 30 天 = 30 格
const WINDOW    = 30 * 86400;
const GAP       = 8 * 3600;   // 相邻两次失败间隔 ≤8 小时即视为同一次中断

const MONITORS = [
    'm-www' => ['id' => 'm-www', 'name' => '官网首页 www.aivapp.cn', 'name_en' => 'Official site www.aivapp.cn'],
    'm-api' => ['id' => 'm-api', 'name' => '接口服务 api.aivapp.cn', 'name_en' => 'API api.aivapp.cn'],
    'm-gitcode' => ['id' => 'm-gitcode', 'name' => '下载仓库 gitcode.com', 'name_en' => 'Download repo gitcode.com'],
    'm-gh'  => ['id' => 'm-gh',  'name' => 'GitHub 代理 gh.aivapp.cn', 'name_en' => 'GitHub proxy gh.aivapp.cn'],
];

function fail(string $msg, int $code = 503): void {
    http_response_code($code);
    echo json_encode(['error' => $msg], JSON_UNESCAPED_UNICODE);
    exit;
}

/** 以 Asia/Shanghai 的 0 点对齐（一天一格），计算当前格起点 */
function cell_start(int $ts): int {
    $off = timezone_offset_get(new DateTimeZone('Asia/Shanghai'), new DateTime('@' . $ts));
    return (int)(floor(($ts + $off) / CELL_SEC) * CELL_SEC - $off);
}

try {
    $pdo = new PDO('sqlite:' . DB_PATH, null, null, [
        PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION,
        PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC,
    ]);
} catch (Throwable $e) {
    fail('db unavailable');
}

$now = time();
$from = cell_start($now) - (CELLS - 1) * CELL_SEC;

/** 某监控在 7 天窗口内的格子聚合，返回 [history, known, okTotal, allTotal] */
function build_history(array $checks, int $from): array {
    $cells = [];
    for ($i = 0; $i < CELLS; $i++) {
        $cells[$from + $i * CELL_SEC] = ['total' => 0, 'ok' => 0];
    }
    foreach ($checks as $c) {
        $s = cell_start((int)$c['ts']);
        if (isset($cells[$s])) {
            $cells[$s]['total']++;
            if ((int)$c['ok'] === 1) $cells[$s]['ok']++;
        }
    }
    $history = [];
    $known = 0; $okTotal = 0; $allTotal = 0;
    foreach ($cells as $s => $agg) {
        $status = 'UNKNOWN';
        $isKnown = $agg['total'] > 0;
        if ($isKnown) {
            $known++;
            $allTotal += $agg['total'];
            $okTotal  += $agg['ok'];
            $ratio = $agg['ok'] / $agg['total'];
            if ($agg['ok'] === 0)        $status = 'DOWN';
            elseif ($ratio < 0.98)       $status = 'DEGRADED';
            else                         $status = 'UP';
        }
        $history[] = [
            'start_ts' => $s,
            'end_ts'   => $s + CELL_SEC,
            'status'   => $status,
            'known'    => $isKnown,
        ];
    }
    return [$history, $known, $okTotal, $allTotal];
}

/** 15 天内连续失败合并成事件 */
function build_incidents(array $checks, int $now, array $mon, int $seqBase): array {
    $runs = [];
    $run = null;
    foreach ($checks as $c) {
        $t = (int)$c['ts'];
        if ((int)$c['ok'] === 0) {
            if ($run === null) {
                $run = ['start' => $t, 'end' => $t, 'n' => 1, 'code' => (int)$c['code']];
            } elseif ($t - $run['end'] <= GAP) {
                $run['end'] = $t; $run['n']++;
            } else {
                $runs[] = $run;
                $run = ['start' => $t, 'end' => $t, 'n' => 1, 'code' => (int)$c['code']];
            }
        } elseif ($run !== null) {
            $runs[] = $run; $run = null;
        }
    }
    if ($run !== null) $runs[] = $run;

    $out = [];
    $k = 0;
    foreach ($runs as $r) {
        $k++;
        $resolved = ($r['end'] < $now - GAP) ? $r['end'] : null;
        $out[] = [
            'monitor_id'  => $mon['id'],
            'incident_id' => $seqBase + $k,
            'title'       => $mon['name'] . ' 探测失败',
            'title_en'    => $mon['name_en'] . ' probe failed',
            'status'      => $resolved ? 'resolved' : 'open',
            'state'       => $resolved ? 'RESOLVED' : 'INVESTIGATING',
            'started_at'  => $r['start'],
            'resolved_at' => $resolved,
            'affected'    => [[
                'monitor_id' => $mon['id'],
                'name'       => $mon['name'],
                'name_en'    => $mon['name_en'],
                'impact'     => 'DOWN',
            ]],
            'updates'     => [[
                'at'    => $r['start'],
                'state' => 'INVESTIGATING',
                'body'  => '探测节点请求失败：HTTP ' . $r['code'] . '，连续 ' . $r['n'] . ' 次采样。',
            ]],
        ];
    }
    return $out;
}

try {
    $pdo->query("SELECT monitor FROM checks LIMIT 1");
} catch (Throwable $e) {
    fail('db schema outdated');
}

$qRecent = $pdo->prepare("SELECT ts, ok, code, ms FROM checks WHERE monitor = :m AND ts >= :f ORDER BY ts ASC");
$qLast   = $pdo->prepare("SELECT ts, ok, code, ms FROM checks WHERE monitor = :m ORDER BY ts DESC LIMIT 1");
$qWindow = $pdo->prepare("SELECT ts, ok, code FROM checks WHERE monitor = :m AND ts >= :f ORDER BY ts ASC");

$outMonitors = [];
$incidents = [];
$anyLive = false;

$i = 0;
foreach (MONITORS as $mid => $mon) {
    $i++;
    $qLast->execute([':m' => $mid]);
    $last = $qLast->fetch();
    if ($last) $anyLive = true;

    $qRecent->execute([':m' => $mid, ':f' => $from]);
    [$history, $known, $okTotal, $allTotal] = build_history($qRecent->fetchAll(), $from);

    $uptime = $allTotal > 0 ? round($okTotal / $allTotal * 100, 2) : null;
    $cur = $last ? ((int)$last['ok'] === 1 ? 'UP' : 'DOWN') : 'UNKNOWN';

    $qWindow->execute([':m' => $mid, ':f' => $now - WINDOW]);
    $incidents = array_merge($incidents, build_incidents($qWindow->fetchAll(), $now, $mon, 100000 + $i * 1000));

    $outMonitors[] = [
        'monitor_id'      => $mid,
        'name'            => $mon['name'],
        'name_en'         => $mon['name_en'],
        'status'          => $cur,
        'uptime'          => $uptime,
        'known_cells'     => $known,
        'total_cells'     => CELLS,
        'last_check_at'   => $last ? (int)$last['ts'] : null,
        'last_latency_ms' => $last ? (int)$last['ms'] : null,
        'history'         => $history,
    ];
}

usort($incidents, static fn($a, $b) => $b['started_at'] <=> $a['started_at']);

echo json_encode([
    'service'             => 'aiverse',
    'generated_at'        => $now,
    'data_state'          => $anyLive ? 'live' : 'collecting',
    'timezone'            => 'Asia/Shanghai',
    'history_cell_seconds'=> CELL_SEC,
    'history_cells'       => CELLS,
    'partial'             => true,
    'monitors'            => $outMonitors,
    'incidents'           => $incidents,
    'maintenances'        => [],
], JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
