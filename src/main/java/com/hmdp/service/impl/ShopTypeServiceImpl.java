package com.hmdp.service.impl;

import com.hmdp.dto.Result;
import com.hmdp.entity.ShopType;
import com.hmdp.mapper.ShopTypeMapper;
import com.hmdp.service.IShopTypeService;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.hmdp.utils.RedisConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * <p>
 *  服务实现类
 * </p>
 *
 * @author 虎哥
 * @since 2021-12-22
 */
@RequiredArgsConstructor
@Service
public class ShopTypeServiceImpl extends ServiceImpl<ShopTypeMapper, ShopType> implements IShopTypeService {
    private final StringRedisTemplate stringRedisTemplate;

    @Override
    public Result queryTypeList() {
        String cacheKey = "cache:shopType:list";
        String shopTypeStr = stringRedisTemplate.opsForValue().get(cacheKey);
        if (shopTypeStr != null) {
            return Result.ok(shopTypeStr);
        }
        List<ShopType> typeList = query().orderByAsc("sort").list();
        if (typeList == null){
            return Result.fail("未查询到数据");
        }
        stringRedisTemplate.opsForValue().set(cacheKey, typeList.toString());


        return Result.ok(typeList);
    }
}
