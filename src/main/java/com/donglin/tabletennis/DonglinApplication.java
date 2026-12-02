package com.donglin.tabletennis;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 动邻——城市乒乓球馆连场预订与智能约球候补平台启动类。
 *
 * @author donglin
 */
@SpringBootApplication
@EnableScheduling
@MapperScan("com.donglin.tabletennis.**.mapper")
public class DonglinApplication {

    public static void main(String[] args) {
        SpringApplication.run(DonglinApplication.class, args);
    }
}
