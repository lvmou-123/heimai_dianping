package com.hmdp.service.impl;

import cn.hutool.core.bean.BeanUtil;
import cn.hutool.core.util.BooleanUtil;
import cn.hutool.core.util.StrUtil;
import cn.hutool.json.JSONUtil;
import com.hmdp.dto.Result;
import com.hmdp.entity.Shop;
import com.hmdp.mapper.ShopMapper;
import com.hmdp.service.IShopService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.RedisCacheUtil;
import com.hmdp.utils.RedisConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.concurrent.TimeUnit;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@Service
@RequiredArgsConstructor
public class ShopServiceImpl extends ServiceImpl<ShopMapper, Shop> implements IShopService {
    private  final StringRedisTemplate redisTemplate;
    private  final RedisCacheUtil redisCacheUtil;

    @Override
    public Result queryById(Long id) {
        Shop shop = redisCacheUtil.queryWithLogicalExpire(RedisConstants.CACHE_SHOP_KEY, id, Shop.class, this::getById, RedisConstants.CACHE_SHOP_TTL);
          if (shop == null){
              return Result.fail("店铺不存在");
          }

        return Result.ok(shop);
    }


    @Override
    public Result update(Shop shop) {

        Long id = shop.getId();
        updateById(shop);
        redisTemplate.delete(RedisConstants.CACHE_SHOP_KEY+id);
        return Result.ok();


    }


//    /**
//     * 使用互斥锁解决缓存穿透
//     * @param id
//     * @return
//     */
//    private Shop queryWithMutex(Long id) {
//        String key= RedisConstants.CACHE_SHOP_KEY+id;
//        String lockKey= RedisConstants.LOCK_SHOP_KEY+id;
//        String shopStr = redisTemplate.opsForValue().get(key);
//        if (StrUtil.isNotBlank(shopStr)) {
//            Shop shop = JSONUtil.toBean(shopStr, Shop.class);
//            return shop;
//        }
//        if (shopStr != null){
//            return null;
//        }
//        Shop shop= null;
//        try {
//            if (!tryLock(lockKey)){
//                Thread.sleep(50);
//                return queryWithMutex(id);
//            }
//            shopStr=redisTemplate.opsForValue().get(key);
//            if (StrUtil.isNotBlank(shopStr)) {
//                shop = JSONUtil.toBean(shopStr, Shop.class);
//                return shop;
//            }
//            shop= getById(id);
//
//
//            if (shop == null) {
//                redisTemplate.opsForValue().set(key,"",RedisConstants.CACHE_NULL_TTL, TimeUnit.MINUTES);
//                return null;
//            }
//            redisTemplate.opsForValue().set(key,JSONUtil.toJsonStr(shop));
//        } catch (InterruptedException e) {
//            throw new RuntimeException(e);}
//        finally {  unLock(lockKey);
//        }
//
//        return shop;
    }


}
