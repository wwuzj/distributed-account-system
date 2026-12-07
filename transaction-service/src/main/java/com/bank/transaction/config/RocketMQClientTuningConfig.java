package com.bank.transaction.config;

import org.apache.rocketmq.client.consumer.DefaultMQPushConsumer;
import org.apache.rocketmq.spring.core.RocketMQTemplate;
import org.apache.rocketmq.spring.support.DefaultRocketMQListenerContainer;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * RocketMQ 客户端超时调优。
 *
 * <p>背景：ClientConfig.mqClientApiTimeout 默认 3000ms。JVM 首次建立到 NameServer 的
 * Netty 连接时要做大量类加载，实测冷启动单次建连约 2.5s，几乎吃满 3s 预算，
 * 导致 DefaultRocketMQListenerContainer 启动阶段的
 * updateTopicRouteInfoFromNameServer 直接超时，Spring 上下文起不来
 * （报 RemotingTimeoutException / wait response timeout）。
 *
 * <p>连接建立后通道复用，后续 RPC 是毫秒级，所以只需放宽首次 RPC 的预算。
 * 这里统一调到 15s，对正常路径无副作用。
 */
@Configuration
public class RocketMQClientTuningConfig {

    /** 冷启动首次 RPC 的超时预算，正常热路径远小于该值 */
    private static final int API_TIMEOUT_MS = 15_000;

    @Bean
    public static BeanPostProcessor rocketMQClientApiTimeoutTuner() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String beanName) {
                // 消费者：容器在 afterPropertiesSet 里创建 consumer，此处已可拿到
                if (bean instanceof DefaultRocketMQListenerContainer container) {
                    DefaultMQPushConsumer consumer = container.getConsumer();
                    if (consumer != null) {
                        consumer.setMqClientApiTimeout(API_TIMEOUT_MS);
                    }
                }
                // 生产者：首次 send 同样会触发路由拉取，一并放宽
                if (bean instanceof RocketMQTemplate template) {
                    template.getProducer().setMqClientApiTimeout(API_TIMEOUT_MS);
                }
                return bean;
            }
        };
    }
}
