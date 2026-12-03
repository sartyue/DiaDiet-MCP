package com.diadiet.engine;

import com.diadiet.model.Food;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 食物库。
 * <p>
 * 数据放在 classpath 的 {@code foods.json}（由前端同一份 FOODS_RAW 导出），
 * 这样"前端演示用的食物"和"后端接口算的食物"是同一批数据，不会各说各话。
 * 后台启动时一次性载入并建立名称索引，之后只读。
 */
@Component
public class FoodDatabase {

    private final List<Food> foods;
    private final Map<String, Food> byName;

    /**
     * 显式标注 @Autowired：本类有两个构造器（一个读 classpath、一个给测试注入内存数据），
     * 不标注的话 Spring 无法决定用哪个，会去找默认构造器然后报 NoSuchMethodException。
     */
    @org.springframework.beans.factory.annotation.Autowired
    public FoodDatabase(ObjectMapper mapper) {
        this(loadFromClasspath(mapper));
    }

    /** 供测试直接注入内存数据，避免依赖 classpath 资源。 */
    public FoodDatabase(List<Food> foods) {
        this.foods = List.copyOf(foods);
        Map<String, Food> index = new LinkedHashMap<>();
        for (Food f : this.foods) {
            index.put(f.name(), f);
        }
        this.byName = Collections.unmodifiableMap(index);
        if (index.size() != this.foods.size()) {
            throw new IllegalStateException("食物库存在重名条目：配餐与核验都按名称对齐，重名会导致取错营养值");
        }
    }

    private static List<Food> loadFromClasspath(ObjectMapper mapper) {
        ClassPathResource res = new ClassPathResource("foods.json");
        try (InputStream in = res.getInputStream()) {
            return mapper.readValue(in, new TypeReference<List<Food>>() {
            });
        } catch (IOException e) {
            throw new UncheckedIOException("无法加载食物库 foods.json", e);
        }
    }

    /** 按名称取食物，找不到返回 null（与 JS 版语义一致，调用方自行判空）。 */
    public Food get(String name) {
        if (name == null) {
            return null;
        }
        return byName.get(name);
    }

    public List<Food> all() {
        return new ArrayList<>(foods);
    }

    public int size() {
        return foods.size();
    }
}
