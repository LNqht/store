package com.qiuhongtao.order;

import com.qiuhongtao.clients.ProductClient;
import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.cloud.openfeign.EnableFeignClients;
import org.springframework.scheduling.annotation.EnableScheduling;


@MapperScan(basePackages = "com.qiuhongtao.order.mapper")
@SpringBootApplication
@EnableFeignClients(clients = {ProductClient.class})
@EnableScheduling
public class OrderApplication {

    public static void main(String[] args) {
        SpringApplication.run(OrderApplication.class,args);
    }
}
