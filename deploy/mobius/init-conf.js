'use strict';
/**
 * Mobius 설정 파일(conf.json) 초기화 스크립트
 *
 * Mobius 3.x 는 최초 기동 시 대화형 터미널에서 설정 값을 입력받아 conf.json 을 만든다.
 * 컨테이너 환경에서는 대화형 입력이 불가능하므로, Mobius 가 제공하는 설정 저장소(tools/conf_store.js)를
 * 그대로 사용하여 환경 변수 값으로 conf.json 과 봉인 파일(conf.seal.json)을 생성한다.
 *
 *   MOBIUS_CSE_BASE      CSEBase 이름            (기본값: Mobius)
 *   MOBIUS_CSE_ID        CSE-ID                  (기본값: /Mobius2)
 *   MOBIUS_SP_ID         SP-ID                   (기본값: //keti.re.kr)
 *   MOBIUS_SUPERUSER     수퍼유저 Origin          (필수)
 *   MOBIUS_PORT          HTTP 포트               (기본값: 7579)
 *   MOBIUS_MQTT_BROKER   알림 발행용 MQTT 브로커   (기본값: localhost)
 *   MOBIUS_MQTT_PORT     MQTT 브로커 포트         (기본값: 1883)
 */
var fs = require('fs');
var path = require('path');

var ROOT = process.env.MOBIUS_HOME || '/opt/mobius';
var FILE = path.join(ROOT, 'conf.json');

// 설정 키 목록은 선택한 DB 백엔드에 따라 달라지므로 conf_store 를 불러오기 전에 지정한다.
global.usedb = 'sqlite';
var ConfStore = require(path.join(ROOT, 'tools', 'conf_store')).ConfStore;
var store = new ConfStore(FILE);

function fail(result) {
    console.error('[init-conf] ' + result.errors.join('\n[init-conf] '));
    process.exit(1);
}

if (!fs.existsSync(FILE)) {
    var superUser = process.env.MOBIUS_SUPERUSER;
    if (!superUser) {
        console.error('[init-conf] MOBIUS_SUPERUSER 환경 변수가 필요합니다.');
        process.exit(1);
    }

    var created = store.create({
        db: 'sqlite',
        cseBase: process.env.MOBIUS_CSE_BASE || 'Mobius',
        cseId: process.env.MOBIUS_CSE_ID || '/Mobius2',
        spId: process.env.MOBIUS_SP_ID || '//keti.re.kr',
        superUser: superUser,
        csebaseport: process.env.MOBIUS_PORT || '7579'
    });
    if (!created.ok) { fail(created); }
    console.log('[init-conf] conf.json 을 생성했습니다: ' + FILE);
} else {
    console.log('[init-conf] 기존 conf.json 을 사용합니다: ' + FILE);
}

// 알림(Notification) 발행용 MQTT 브로커 정보는 매 기동마다 환경 변수 값으로 맞춘다.
var updated = store.update({
    mqttBroker: process.env.MOBIUS_MQTT_BROKER || 'localhost',
    mqttPort: process.env.MOBIUS_MQTT_PORT || '1883'
});
if (!updated.ok) { fail(updated); }
updated.changed.forEach(function (c) {
    console.log('[init-conf] ' + c.key + ': ' + c.from + ' -> ' + c.to);
});
