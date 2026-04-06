package com.hmdp.utils;

import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONObject;
import cn.hutool.json.JSONUtil;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

/**
 * Redis 缓存工具类
 * 1. 解决缓存穿透（空值缓存）
 * 2. 解决缓存击穿（互斥锁 & 逻辑过期）
 * 3. 支持任意 ID 类型
 * 4. 时间类型使用 LocalDateTime
 *
 * @param <ID> ID 的泛型类型 (如 Long, String)
 */
@Slf4j
@Component
public class RedisCacheUtil<ID> {

    private final StringRedisTemplate redisTemplate;
    
    // 线程池用于逻辑过期方案的异步重建
    private static final ExecutorService CACHE_REBUILD_EXECUTOR = Executors.newFixedThreadPool(10);

    // 锁的默认过期时间
    private static final long LOCK_EXPIRE_SECONDS = 10;

    public RedisCacheUtil(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
    }

    // ==========================================
    // 方案一：互斥锁 (参考你的代码逻辑)
    // ==========================================

    /**
     * 使用互斥锁解决缓存击穿/穿透
     * 逻辑完全复刻你提供的代码，改为泛型实现
     *
     * @param keyPrefix  缓存前缀 (例如 "cache:shop:")
     * @param id         业务ID
     * @param type       返回对象的类型
     * @param dbFallback 数据库查询回调 (例如 this::getById)
     * @param ttl        缓存物理过期时间 (分钟)
     * @return 查询结果
     */
    public <T> T queryWithMutexLock(String keyPrefix, ID id, Class<T> type, Function<ID, T> dbFallback, long ttl) {
        String key = keyPrefix + id;
        String lockKey = "lock:" + key; // 锁的 Key

        // 1. 查询缓存
        String json = redisTemplate.opsForValue().get(key);
        
        // 2. 命中缓存 (判断不为空且不是空值标记)
        // 注意：这里假设空字符串 "" 代表空值缓存，对应你代码中的 set(key, "")
        if (StrUtil.isNotBlank(json)) {
            return JSONUtil.toBean(json, type);
        }

        // 3. 缓存未命中
        // 判断是否为空值标记 (你代码中 shopStr != null 但为空字符串的情况)
        if (json != null) { 
            return null;
        }

        T result = null;
        try {
            // 4. 尝试获取互斥锁
            if (!tryLock(lockKey)) {
                // 获取锁失败，休眠重试
                Thread.sleep(50);
                return queryWithMutexLock(keyPrefix, id, type, dbFallback, ttl);
            }

            // 5. 获取锁成功，双重检查缓存
            json = redisTemplate.opsForValue().get(key);
            if (StrUtil.isNotBlank(json)) {
                return JSONUtil.toBean(json, type);
            }
            if (json != null) {
                return null;
            }

            // 6. 查询数据库
            result = dbFallback.apply(id);

            // 7. 写入 Redis
            if (result == null) {
                // 解决穿透：写入空值，设置短过期时间
                redisTemplate.opsForValue().set(key, "", ttl > 2 ? 2 : ttl, TimeUnit.MINUTES);
            } else {
                // 写入正常数据
                redisTemplate.opsForValue().set(key, JSONUtil.toJsonStr(result), ttl, TimeUnit.MINUTES);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.error("线程被中断", e);
            throw new RuntimeException(e);
        } finally {
            // 8. 释放锁
            unlock(lockKey);
        }

        return result;
    }

    // ==========================================
    // 方案二：逻辑过期 (LocalDateTime)
    // ==========================================

    /**
     * 使用逻辑过期解决缓存击穿
     *
     * @param keyPrefix  缓存前缀
     * @param id         业务ID
     * @param type       返回对象的类型
     * @param dbFallback 数据库查询回调
     * @param ttl        逻辑过期时间 (分钟)
     * @return 查询结果
     */
    public <T> T queryWithLogicalExpire(String keyPrefix, ID id, Class<T> type, Function<ID, T> dbFallback, long ttl) {
        String key = keyPrefix + id;
        String lockKey = "lock:" + key;

        // 1. 查询缓存
        String json = redisTemplate.opsForValue().get(key);
        if (StrUtil.isBlank(json)) {
            // 缓存彻底不存在，直接查库（或者也可以加锁重建，这里简化处理）
            T result = dbFallback.apply(id);
            if (result != null) {
                saveWithLogicalExpire(key, result, ttl);
            }
            return result;
        }

        // 2. 解析数据 (包含逻辑过期时间)
        // 假设存储的是 JSONObject 或 Map，或者自定义对象
        // 这里为了通用性，我们先转成 JSONObject 读取过期时间，再转成目标对象
        // 注意：实际存储时建议存储为包含 data 和 expireTime 的 JSON 对象
        JSONObject jsonObject = JSONUtil.parseObj(json);
        
        // 获取逻辑过期时间 (字段名约定为 "expireTime")
        LocalDateTime expireTime = jsonObject.get("expireTime", LocalDateTime.class);
        
        // 获取实际数据 (字段名约定为 "data")
        String dataJson = jsonObject.get("data", String.class);
        T result = JSONUtil.toBean(dataJson, type);

        // 3. 判断是否过期
        if (expireTime.isAfter(LocalDateTime.now())) {
            // 未过期，直接返回
            return result;
        }

        // 4. 已过期，尝试重建缓存
        try {
            if (tryLock(lockKey)) {
                // 获取锁成功，开启异步线程重建
                CACHE_REBUILD_EXECUTOR.submit(() -> {
                    try {
                        T newResult = dbFallback.apply(id);
                        if (newResult != null) {
                            saveWithLogicalExpire(key, newResult, ttl);
                        }
                    } catch (Exception e) {
                        log.error("异步重建缓存失败: {}", key, e);
                    } finally {
                        unlock(lockKey);
                    }
                });
            }
        } catch (Exception e) {
            log.error("获取锁失败", e);
        }

        // 5. 返回旧数据（保证高可用）
        return result;
    }

    // ==========================================
    // 辅助方法
    // ==========================================

    /**
     * 尝试获取锁 (SETNX)
     */
    private boolean tryLock(String key) {
        Boolean flag = redisTemplate.opsForValue().setIfAbsent(key, "1", LOCK_EXPIRE_SECONDS, TimeUnit.SECONDS);
        return Boolean.TRUE.equals(flag);
    }

    /**
     * 释放锁 (DEL)
     */
    private void unlock(String key) {
        redisTemplate.delete(key);
    }

    /**
     * 保存带有逻辑过期的数据
     * 数据结构: { "data": {...}, "expireTime": "2026-05-06T14:25:55" }
     */
    private <T> void saveWithLogicalExpire(String key, T data, long ttlMinutes) {
        try {
            JSONObject json = new JSONObject();
            json.set("data", JSONUtil.toJsonStr(data));
            json.set("expireTime", LocalDateTime.now().plusMinutes(ttlMinutes));
            
            // 设置一个很大的物理过期时间，防止内存泄漏
            redisTemplate.opsForValue().set(key, json.toString(), 30, TimeUnit.DAYS);
        } catch (Exception e) {
            log.error("保存逻辑过期数据失败", e);
        }
    }
}