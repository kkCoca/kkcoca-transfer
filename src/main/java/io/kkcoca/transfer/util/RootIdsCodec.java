package io.kkcoca.transfer.util;

import io.kkcoca.transfer.control.exception.ControlException;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * 批次根对象 ID 编解码器。
 *
 * @author by AI.Coding
 * @date 2026-05-07
 */
public class RootIdsCodec {

    /** 根对象 ID 分隔符。 */
    private static final String SEPARATOR = ",";

    /**
     * 将根对象 ID 编码为逗号分隔文本。
     *
     * @param rootIds 根对象 ID 集合
     * @return 逗号分隔 ID 文本
     */
    public String encode(List<Long> rootIds) {
        if (CollectionUtils.isEmpty(rootIds)) {
            return "";
        }
        return rootIds.stream()
                .map(String::valueOf)
                .collect(Collectors.joining(SEPARATOR));
    }

    /**
     * 将逗号分隔文本解码为根对象 ID 集合。
     *
     * @param rootIds 根对象 ID 文本
     * @return 根对象 ID 集合
     */
    public List<Long> decode(String rootIds) {
        List<Long> result = new ArrayList<Long>();
        if (!StringUtils.hasText(rootIds)) {
            return result;
        }
        String[] tokens = rootIds.split(SEPARATOR);
        for (String token : tokens) {
            String value = token.trim();
            if (StringUtils.hasText(value)) {
                result.add(parseRootId(value));
            }
        }
        return result;
    }

    /**
     * 统计根对象 ID 数量。
     *
     * @param rootIds 根对象 ID 文本
     * @return 根对象 ID 数量
     */
    public int count(String rootIds) {
        return decode(rootIds).size();
    }

    /**
     * 解析单个根对象 ID。
     *
     * @param value ID 文本
     * @return Long ID
     */
    private Long parseRootId(String value) {
        try {
            // rootIds 是跨 WP2/WP3 的批次边界，非法 ID 必须尽早暴露。
            return Long.valueOf(value);
        } catch (NumberFormatException e) {
            throw new ControlException("根对象ID格式非法：" + value, e);
        }
    }
}
