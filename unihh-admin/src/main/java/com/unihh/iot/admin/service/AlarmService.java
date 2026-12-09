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

package com.unihh.iot.admin.service;

import com.unihh.iot.common.model.AlarmRecord;
import java.util.List;
import java.util.Map;

public interface AlarmService {
    List<AlarmRecord> getAlarmList(String keyword, String alarmLevel, Integer status, String ruleId);
    Map<String, Object> getAlarmPage(String keyword, String alarmLevel, Integer status, String ruleId, Integer pageNum, Integer pageSize);
    AlarmRecord getAlarmById(String alarmId);
    boolean createAlarm(AlarmRecord alarm);
    boolean acknowledgeAlarm(String alarmId, String handleUser, String remark);
    int batchAcknowledgeAlarms(List<String> alarmIds, String handleUser, String remark);
    boolean resolveAlarm(String alarmId, String handleUser, String remark);
    boolean deleteAlarm(String alarmId);
}
