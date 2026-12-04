package io.kkcoca.transfer.database.event;

import io.kkcoca.transfer.database.connection.DatabaseConfiguration;
import io.kkcoca.transfer.database.connection.DatabaseConnectionConfiguration;
import io.kkcoca.transfer.database.connection.DatabaseEnvironmentIdentity;
import io.kkcoca.transfer.database.connection.DatabaseRole;
import org.junit.Assert;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.List;

/** 数据库环境事件同步发布语义测试。 */
public class DefaultDatabaseEnvironmentEventPublisherTest {

    @Test
    public void publishShouldNotifyListenersSynchronouslyInRegistrationOrder() {
        final List<String> notifications = new ArrayList<String>();
        DefaultDatabaseEnvironmentEventPublisher publisher = new DefaultDatabaseEnvironmentEventPublisher(
                Arrays.asList(listener("reader", notifications), listener("writer", notifications)));

        publisher.publish(environmentChanged());

        Assert.assertEquals(Arrays.asList("reader", "writer"), notifications);
    }

    @Test
    public void publishShouldPropagateListenerFailureAndStopFollowingListeners() {
        final List<String> notifications = new ArrayList<String>();
        DatabaseEnvironmentChangedListener failingListener = new DatabaseEnvironmentChangedListener() {
            @Override
            public void onDatabaseEnvironmentChanged(DatabaseEnvironmentChanged event) {
                notifications.add("failing");
                throw new IllegalStateException("cache invalidation failed");
            }
        };
        DefaultDatabaseEnvironmentEventPublisher publisher = new DefaultDatabaseEnvironmentEventPublisher(
                Arrays.asList(failingListener, listener("skipped", notifications)));

        try {
            publisher.publish(environmentChanged());
            Assert.fail("监听器异常必须阻止数据库切换继续完成");
        } catch (IllegalStateException expected) {
            Assert.assertEquals("cache invalidation failed", expected.getMessage());
        }
        Assert.assertEquals(Arrays.asList("failing"), notifications);
    }

    private DatabaseEnvironmentChangedListener listener(final String name, final List<String> notifications) {
        return new DatabaseEnvironmentChangedListener() {
            @Override
            public void onDatabaseEnvironmentChanged(DatabaseEnvironmentChanged event) {
                notifications.add(name);
            }
        };
    }

    private DatabaseEnvironmentChanged environmentChanged() {
        DatabaseEnvironmentIdentity previous = configuration("jdbc:mysql://old-source", "jdbc:mysql://old-target")
                .identity();
        DatabaseEnvironmentIdentity current = configuration("jdbc:mysql://new-source", "jdbc:mysql://new-target")
                .identity();
        return new DatabaseEnvironmentChanged(1L, previous, current,
                EnumSet.of(DatabaseRole.SOURCE, DatabaseRole.TARGET),
                DatabaseEnvironmentChangeReason.ACTIVATED);
    }

    private DatabaseConfiguration configuration(String sourceUrl, String archiveUrl) {
        DatabaseConnectionConfiguration source = connection(sourceUrl);
        DatabaseConnectionConfiguration target = connection(archiveUrl);
        return new DatabaseConfiguration(source, target);
    }

    private DatabaseConnectionConfiguration connection(String jdbcUrl) {
        return new DatabaseConnectionConfiguration(null, null, null, jdbcUrl,
                null, null, null);
    }
}
