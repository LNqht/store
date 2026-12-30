package com.qiuhongtao.user.controller;

import com.qiuhongtao.param.AddressParam;
import com.qiuhongtao.user.service.AddressService;
import com.qiuhongtao.utils.R;
import com.store.security.AuthContext;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/user/address")
public class FrontAddressController {

    @Autowired
    private AddressService addressService;

    @PostMapping("list")
    public R list(){
        Integer userId = AuthContext.userId();
        if (userId == null) {
            return R.NO_LOGIN();
        }
        return addressService.list(userId);
    }


    @PostMapping("save")
    public R save(@RequestBody AddressParam address){
        Integer userId = AuthContext.userId();
        if (userId == null) {
            return R.NO_LOGIN();
        }
        address.setUserId(userId);
        return addressService.save(address);
    }


    @PostMapping("remove")
    public R remove(@RequestBody Map<String,Integer> params){
        Integer userId = AuthContext.userId();
        if (userId == null) {
            return R.NO_LOGIN();
        }
        Integer id = params == null ? null : params.get("id");
        return addressService.remove(id, userId);
    }


}
