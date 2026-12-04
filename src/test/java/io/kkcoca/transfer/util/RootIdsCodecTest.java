package io.kkcoca.transfer.util;

import io.kkcoca.transfer.control.exception.ControlException;
import org.junit.Assert;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

/**
 * 批次根对象 ID 编解码器测试。
 *
 * @author by AI.Coding
 * @date 2026-05-07
 */
public class RootIdsCodecTest {

    /**
     * 编码应生成逗号分隔 ID 文本。
     */
    @Test
    public void encodeShouldJoinLongIdsWithComma() {
        RootIdsCodec codec = new RootIdsCodec();

        Assert.assertEquals("1,2,3", codec.encode(Arrays.asList(1L, 2L, 3L)));
    }

    /**
     * 解码应返回 Long ID 集合。
     */
    @Test
    public void decodeShouldParseCommaSeparatedLongIds() {
        RootIdsCodec codec = new RootIdsCodec();

        Assert.assertEquals(Arrays.asList(1L, 2L, 3L), codec.decode("1, 2,3"));
    }

    /**
     * 空文本应解码为空集合。
     */
    @Test
    public void decodeShouldReturnEmptyListForBlankText() {
        RootIdsCodec codec = new RootIdsCodec();

        Assert.assertEquals(Collections.emptyList(), codec.decode(" "));
        Assert.assertEquals(0, codec.count(null));
    }

    /**
     * 非法 ID 应抛出控制模型异常。
     */
    @Test(expected = ControlException.class)
    public void decodeShouldRejectInvalidLongId() {
        RootIdsCodec codec = new RootIdsCodec();

        codec.decode("1,abc,3");
    }
}
