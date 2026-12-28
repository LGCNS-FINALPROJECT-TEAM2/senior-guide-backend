package com.dotori.account.consent;

/** 계약 C1 ConsentType. 적힌 순서대로 응답에 나간다. byDefault = 한 번도 고르지 않았을 때의 agreed(C1 accountConsentsGet). */
enum ConsentType {
    AI_OVERSEAS_TRANSFER(false),
    ROUTE_SHARE(true),
    UTTERANCE_STORE(false),
    SCREEN_IMAGE(false);

    final boolean byDefault;

    ConsentType(boolean byDefault) {
        this.byDefault = byDefault;
    }
}
