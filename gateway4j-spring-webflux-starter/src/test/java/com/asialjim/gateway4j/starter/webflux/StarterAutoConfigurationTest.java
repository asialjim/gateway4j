/*
 * Copyright 2014-2026 <a href="mailto:asialjim@hotmail.com">Asial Jim</a>
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.asialjim.gateway4j.starter.webflux;

import com.asialjim.gateway4j.route.RouteSource;
import com.asialjim.gateway4j.route.RouteSpec;
import com.asialjim.gateway4j.security.Authenticator;
import com.asialjim.gateway4j.security.CredentialForwardingInjector;
import com.asialjim.gateway4j.security.IdentityInjector;
import com.asialjim.gateway4j.security.Principal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * starter 自动配置的冒烟测试。
 *
 * <h2>为什么这一层必须单独测</h2>
 *
 * <p>踩过一次：{@code starter} 里注册的 {@code eraseOnlyIdentityInjector}
 * 用 {@code @ConditionalOnMissingBean} 抢先占了 {@link IdentityInjector} 的位置，
 * 导致真正想要的 {@link CredentialForwardingInjector} 从来没生效。
 *
 * <p>表现是：认证成功（日志里有"认证-成功"），但下游一个身份头都收不到。
 * <b>单元测试完全发现不了</b>——它们传入的是自己 new 的 injector，走不到自动配置。
 *
 * <p>所以这里断言的是"容器里最终生效的是哪个实现类"，而不是行为细节。
 *
 * @author Asial Jim
 */
class StarterAutoConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(
                    GatewayWebFluxStarterAutoConfiguration.class))
            .withBean("testRouteSource", RouteSource.class, StarterAutoConfigurationTest::routeSource);

    private static RouteSource routeSource() {
        return new RouteSource() {
            @Override
            public List<RouteSpec> load() {
                return List.of();
            }

            @Override
            public boolean subscribe(RouteChangeCallback callback) {
                return false;
            }

            @Override
            public String sourceId() {
                return "test:empty";
            }
        };
    }

    @Test
    @DisplayName("没配 IdentityInjector 时，默认的是 CredentialForwardingInjector")
    void defaultInjectorIsCredentialForwarding() {
        runner.run(context -> {
            IdentityInjector injector = context.getBean(IdentityInjector.class);

            /*
             * 关键断言：具体实现类。
             *
             * 这条测试就是为了挡住"eraseOnlyIdentityInjector 抢位"那个 bug 复现——
             * 那时这里会拿到 IdentityInjector$$Lambda。
             */
            assertInstanceOf(CredentialForwardingInjector.class, injector,
                    "缺省注入器必须是 CredentialForwardingInjector，实际："
                            + injector.getClass().getName());
        });
    }

    @Test
    @DisplayName("默认注入器真的会写出身份头 —— 不是「只抹不写」")
    void defaultInjectorActuallyWritesHeaders() {
        runner.run(context -> {
            IdentityInjector injector = context.getBean(IdentityInjector.class);

            var headers = injector.inject(
                    Principal.of("10086", "sess-1"),
                    com.asialjim.gateway4j.security.Credential.ofToken("tk", "csrf"));

            // 三条都必须有值 —— 只抹不写的话这里是三个 null
            assertEquals("10086", headers.get("x-user-id"));
            assertEquals("sess-1", headers.get("x-session-id"));
            assertEquals("tk", headers.get("x-user-token"));
            assertEquals("csrf", headers.get("x-user-csrf"));
        });
    }

    @Test
    @DisplayName("没配 Authenticator 时用 denyAll —— 安全失败")
    void defaultAuthenticatorDeniesAll() {
        runner.run(context -> {
            Authenticator authenticator = context.getBean(Authenticator.class);

            assertTrue(authenticator.authenticate(
                    com.asialjim.gateway4j.security.Credential.ofToken("any")).isEmpty(),
                    "缺省认证器必须拒绝一切");
        });
    }

    @Test
    @DisplayName("使用方自己提供 IdentityInjector 时，以他的为准")
    void userInjectorWins() {
        runner.withBean("myInjector", IdentityInjector.class,
                        () -> (p, c) -> java.util.Map.of("x-custom", p.userid()))
              .run(context -> {
                  IdentityInjector injector = context.getBean(IdentityInjector.class);

                  assertFalse(injector instanceof CredentialForwardingInjector,
                          "使用方提供的注入器不该被默认实现覆盖");

                  var headers = injector.inject(Principal.of("u", "s"),
                          com.asialjim.gateway4j.security.Credential.ofToken("t"));
                  assertEquals("u", headers.get("x-custom"));
              });
    }

    @Test
    @DisplayName("使用方自己提供 Authenticator 时，以他的为准")
    void userAuthenticatorWins() {
        runner.withBean("myAuth", Authenticator.class,
                        () -> c -> Optional.of(Principal.of("u", "s")))
              .run(context -> {
                  Authenticator authenticator = context.getBean(Authenticator.class);

                  assertTrue(authenticator.authenticate(
                          com.asialjim.gateway4j.security.Credential.ofToken("t")).isPresent());
              });
    }
}
