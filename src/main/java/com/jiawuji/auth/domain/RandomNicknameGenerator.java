package com.jiawuji.auth.domain;

import java.util.concurrent.ThreadLocalRandom;

/** 注册时生成随机昵称：「修饰语 + 的 + 名词」，任意组合都通顺，长度 5-6 个字符。 */
public final class RandomNicknameGenerator {

    private static final String[] PREFIXES = {
            "爱收纳的", "爱整洁的", "爱整理的", "爱干净的", "细心的", "勤劳的",
            "节俭的", "会持家的", "暖心的", "灵巧的", "清爽的", "靠谱的"
    };

    private static final String[] NOUNS = {
            "橘子", "小鹿", "松鼠", "柚子", "灯笼", "棉被", "蜂蜜", "青柠",
            "豆包", "椰子", "南瓜", "核桃", "小米", "芝麻", "布丁", "汤圆"
    };

    private RandomNicknameGenerator() {
    }

    public static String next() {
        ThreadLocalRandom random = ThreadLocalRandom.current();
        return PREFIXES[random.nextInt(PREFIXES.length)] + NOUNS[random.nextInt(NOUNS.length)];
    }
}
