package com.cloudflow.autoscaling.kubernetes;

import io.fabric8.kubernetes.client.KubernetesClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "cloudflow.kubernetes.enabled", havingValue = "true")
public class AutoscalingKubernetesConfig {

  @Bean
  HpaOperations hpaOperations(KubernetesClient client) {
    return new Fabric8HpaOperations(client);
  }
}
