/*
 * Copyright (c) 2026 unihh.com All Rights Reserved.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Website: https://unihh.com
 * Author: deversun
 */

package com.unihh.iot.admin.dao;

import com.unihh.iot.common.model.AlarmRecord;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Repository
public class AlarmDao {

    /** 非分页全量查询的安全上限，防止历史数据堆积导致全表扫描、内存溢出与 10000ms 接口超时 */
    private static final int DEFAULT_MAX_LIMIT = 200;

    /** KPI 统计短周期内存缓存窗口 (3秒)，在连续翻页或并发请求时避免重复聚合扫描，写操作时立即失效 */
    private static final long STATS_CACHE_TTL_MS = 3_000L;
    private volatile Map<String, Object> cachedStats = null;
    private volatile long cachedStatsTime = 0L;

    @Autowired(required = false)
    private JdbcTemplate jdbcTemplate;

    /** 静态零反射 RowMapper，避免大数据量下 BeanPropertyRowMapper 反射带来的 CPU 与 GC 开销 */
    private static final RowMapper<AlarmRecord> ALARM_ROW_MAPPER = new RowMapper<AlarmRecord>() {
        @Override
        public AlarmRecord mapRow(ResultSet rs, int rowNum) throws SQLException {
            AlarmRecord record = new AlarmRecord();
            record.setId(rs.getLong("id"));
            record.setAlarmId(rs.getString("alarm_id"));
            record.setRuleId(rs.getString("rule_id"));
            record.setDeviceId(rs.getString("device_id"));
            record.setDeviceName(rs.getString("device_name"));
            record.setModelKey(rs.getString("model_key"));
            record.setMetric(rs.getString("metric"));
            record.setAlarmLevel(rs.getString("alarm_level"));
            record.setAlarmTitle(rs.getString("alarm_title"));
            record.setTriggerValue(rs.getString("trigger_value"));
            record.setThresholdDesc(rs.getString("threshold_desc"));
            int statusVal = rs.getInt("status");
            record.setStatus(rs.wasNull() ? 0 : statusVal);
            record.setAlarmTime(rs.getTimestamp("alarm_time"));
            record.setHandleTime(rs.getTimestamp("handle_time"));
            record.setHandleUser(rs.getString("handle_user"));
            record.setRemark(rs.getString("remark"));
            return record;
        }
    };

    private void invalidateStatsCache() {
        this.cachedStatsTime = 0L;
    }

    private void buildWhereClause(StringBuilder sql, List<Object> params,
                                  String keyword, String alarmLevel, Integer status, String ruleId) {
        if (keyword != null && !keyword.trim().isEmpty()) {
            sql.append("AND (alarm_id LIKE ? OR device_id LIKE ? OR device_name LIKE ? OR alarm_title LIKE ? OR metric LIKE ?) ");
            String kw = "%" + keyword.trim() + "%";
            params.add(kw);
            params.add(kw);
            params.add(kw);
            params.add(kw);
            params.add(kw);
        }
        if (alarmLevel != null && !alarmLevel.trim().isEmpty()) {
            sql.append("AND alarm_level = ? ");
            params.add(alarmLevel.trim());
        }
        if (status != null) {
            sql.append("AND status = ? ");
            params.add(status);
        }
        if (ruleId != null && !ruleId.trim().isEmpty()) {
            sql.append("AND rule_id = ? ");
            params.add(ruleId.trim());
        }
    }

    public List<AlarmRecord> findAll(String keyword, String alarmLevel, Integer status, String ruleId) {
        if (jdbcTemplate == null) return new ArrayList<>();
        return findPage(keyword, alarmLevel, status, ruleId, 1, DEFAULT_MAX_LIMIT);
    }

    /**
     * 服务端高性能分页查询 (采用延迟关联覆盖索引扫描，避免深度分页回表开销)
     */
    public List<AlarmRecord> findPage(String keyword, String alarmLevel, Integer status, String ruleId,
                                      int pageNum, int pageSize) {
        if (jdbcTemplate == null) return new ArrayList<>();
        int safePage = Math.max(1, pageNum);
        int safeSize = Math.min(Math.max(1, pageSize), 500);
        int offset = (safePage - 1) * safeSize;

        StringBuilder innerWhere = new StringBuilder("WHERE 1=1 ");
        List<Object> params = new ArrayList<>();
        buildWhereClause(innerWhere, params, keyword, alarmLevel, status, ruleId);

        String sql = "SELECT a.id, a.alarm_id, a.rule_id, a.device_id, a.device_name, a.model_key, a.metric, "
                + "a.alarm_level, a.alarm_title, a.trigger_value, a.threshold_desc, a.status, "
                + "a.alarm_time, a.handle_time, a.handle_user, a.remark "
                + "FROM iot_alarm a "
                + "INNER JOIN (SELECT id FROM iot_alarm " + innerWhere + "ORDER BY id DESC LIMIT ? OFFSET ?) page_ids "
                + "ON a.id = page_ids.id "
                + "ORDER BY a.id DESC";

        params.add(safeSize);
        params.add(offset);
        return jdbcTemplate.query(sql, params.toArray(), ALARM_ROW_MAPPER);
    }

    public int count(String keyword, String alarmLevel, Integer status, String ruleId) {
        if (jdbcTemplate == null) return 0;
        boolean noFilter = (keyword == null || keyword.trim().isEmpty())
                && (alarmLevel == null || alarmLevel.trim().isEmpty())
                && status == null
                && (ruleId == null || ruleId.trim().isEmpty());
        if (noFilter) {
            Map<String, Object> stats = getAlarmStats();
            Object totalObj = stats.get("totalCount");
            if (totalObj instanceof Number) {
                return ((Number) totalObj).intValue();
            }
        }
        StringBuilder sql = new StringBuilder("SELECT COUNT(*) FROM iot_alarm WHERE 1=1 ");
        List<Object> params = new ArrayList<>();
        buildWhereClause(sql, params, keyword, alarmLevel, status, ruleId);
        Integer total = jdbcTemplate.queryForObject(sql.toString(), params.toArray(), Integer.class);
        return total != null ? total : 0;
    }

    /**
     * 基于覆盖索引 (idx_alarm_status_id / idx_alarm_level_id / idx_alarm_time) 查询顶部 KPI 统计指标
     */
    public Map<String, Object> getAlarmStats() {
        long now = System.currentTimeMillis();
        Map<String, Object> localCache = this.cachedStats;
        if (localCache != null && (now - this.cachedStatsTime) < STATS_CACHE_TTL_MS) {
            return new HashMap<>(localCache);
        }

        Map<String, Object> stats = new HashMap<>();
        stats.put("totalCount", 0);
        stats.put("pendingCount", 0);
        stats.put("criticalCount", 0);
        stats.put("resolvedCount", 0);
        stats.put("todayCount", 0);
        stats.put("resolutionRate", 100);
        if (jdbcTemplate == null) return stats;

        try {
            int totalCount = 0;
            int pendingCount = 0;
            int resolvedCount = 0;
            List<Map<String, Object>> statusRows = jdbcTemplate.queryForList(
                    "SELECT status, COUNT(*) AS cnt FROM iot_alarm GROUP BY status");
            if (statusRows != null) {
                for (Map<String, Object> row : statusRows) {
                    int st = toInt(row.get("status"));
                    int cnt = toInt(row.get("cnt"));
                    totalCount += cnt;
                    if (st == 0) {
                        pendingCount += cnt;
                    } else if (st == 1 || st == 2) {
                        resolvedCount += cnt;
                    }
                }
            }

            int criticalCount = 0;
            List<Map<String, Object>> levelRows = jdbcTemplate.queryForList(
                    "SELECT alarm_level, COUNT(*) AS cnt FROM iot_alarm WHERE alarm_level IN ('CRITICAL', 'HIGH') GROUP BY alarm_level");
            if (levelRows != null) {
                for (Map<String, Object> row : levelRows) {
                    criticalCount += toInt(row.get("cnt"));
                }
            }

            Integer todayVal = jdbcTemplate.queryForObject(
                    "SELECT COUNT(*) FROM iot_alarm WHERE alarm_time >= CURDATE()", Integer.class);
            int todayCount = todayVal != null ? todayVal : 0;
            int resolutionRate = totalCount > 0 ? (int) Math.round((resolvedCount * 100.0) / totalCount) : 100;

            stats.put("totalCount", totalCount);
            stats.put("pendingCount", pendingCount);
            stats.put("criticalCount", criticalCount);
            stats.put("resolvedCount", resolvedCount);
            stats.put("todayCount", todayCount);
            stats.put("resolutionRate", resolutionRate);

            this.cachedStats = Collections.unmodifiableMap(new HashMap<>(stats));
            this.cachedStatsTime = System.currentTimeMillis();
        } catch (Exception ignored) {
        }
        return stats;
    }

    private int toInt(Object val) {
        if (val instanceof Number) {
            return ((Number) val).intValue();
        }
        if (val != null) {
            try {
                return Integer.parseInt(val.toString());
            } catch (NumberFormatException ignored) {
            }
        }
        return 0;
    }

    public AlarmRecord findByAlarmId(String alarmId) {
        if (jdbcTemplate == null) return null;
        String sql = "SELECT * FROM iot_alarm WHERE alarm_id = ?";
        List<AlarmRecord> list = jdbcTemplate.query(sql, new Object[]{alarmId}, ALARM_ROW_MAPPER);
        return list.isEmpty() ? null : list.get(0);
    }

    public int updateStatus(String alarmId, int status, String handleUser, String remark) {
        if (jdbcTemplate == null || alarmId == null) return 0;
        String user = handleUser != null ? handleUser : "admin";
        Date now = new Date();
        String sql = "UPDATE iot_alarm SET status = ?, handle_time = ?, handle_user = ?, remark = ? WHERE alarm_id = ?";
        int updated = jdbcTemplate.update(sql, status, now, user, remark, alarmId);
        if (updated == 0 && alarmId.matches("\\d+")) {
            updated = jdbcTemplate.update(
                    "UPDATE iot_alarm SET status = ?, handle_time = ?, handle_user = ?, remark = ? WHERE id = ?",
                    status, now, user, remark, Long.parseLong(alarmId));
        }
        if (updated > 0) {
            invalidateStatsCache();
        }
        return updated;
    }

    public int batchUpdateStatus(List<String> alarmIds, int status, String handleUser, String remark) {
        if (jdbcTemplate == null || alarmIds == null || alarmIds.isEmpty()) return 0;
        String placeholders = String.join(",", Collections.nCopies(alarmIds.size(), "?"));
        String sql = "UPDATE iot_alarm SET status = ?, handle_time = ?, handle_user = ?, remark = ? WHERE alarm_id IN (" + placeholders + ")";
        List<Object> params = new ArrayList<>(alarmIds.size() + 4);
        params.add(status);
        params.add(new Date());
        params.add(handleUser != null ? handleUser : "admin");
        params.add(remark);
        params.addAll(alarmIds);
        int updated = jdbcTemplate.update(sql, params.toArray());
        if (updated > 0) {
            invalidateStatsCache();
        }
        return updated;
    }

    public int insert(AlarmRecord alarm) {
        if (jdbcTemplate == null || alarm == null) return 0;
        String sql = "INSERT INTO iot_alarm (alarm_id, rule_id, device_id, device_name, model_key, metric, alarm_level, alarm_title, trigger_value, threshold_desc, status, alarm_time) " +
                "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        int inserted = jdbcTemplate.update(sql,
                alarm.getAlarmId(),
                alarm.getRuleId(),
                alarm.getDeviceId(),
                alarm.getDeviceName(),
                alarm.getModelKey(),
                alarm.getMetric(),
                alarm.getAlarmLevel() != null ? alarm.getAlarmLevel() : "WARN",
                alarm.getAlarmTitle(),
                alarm.getTriggerValue(),
                alarm.getThresholdDesc(),
                alarm.getStatus() != null ? alarm.getStatus() : 0,
                alarm.getAlarmTime() != null ? alarm.getAlarmTime() : new Date());
        if (inserted > 0) {
            invalidateStatsCache();
        }
        return inserted;
    }

    public int delete(String alarmId) {
        if (jdbcTemplate == null) return 0;
        String sql = "DELETE FROM iot_alarm WHERE alarm_id = ?";
        int deleted = jdbcTemplate.update(sql, alarmId);
        if (deleted > 0) {
            invalidateStatsCache();
        }
        return deleted;
    }
}
