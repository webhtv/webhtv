package com.fongmi.android.tv.bean;

import android.os.Parcel;
import android.os.Parcelable;
import android.text.TextUtils;

import com.fongmi.android.tv.App;
import com.github.catvod.utils.Trans;
import com.google.common.base.Predicates;
import com.google.common.collect.Iterables;
import com.google.gson.JsonElement;
import com.google.gson.annotations.SerializedName;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class Filter implements Parcelable {

    @SerializedName("key")
    private String key;
    @SerializedName("name")
    private String name;
    @SerializedName("init")
    private String init;
    @SerializedName("value")
    private List<Value> value;

    public Filter() {
    }

    protected Filter(Parcel in) {
        this.key = in.readString();
        this.name = in.readString();
        this.init = in.readString();
        this.value = new ArrayList<>();
        in.readList(this.value, Value.class.getClassLoader());
    }

    public static Filter objectFrom(JsonElement element) {
        return App.gson().fromJson(element, Filter.class);
    }

    public static List<Filter> arrayFrom(String result) {
        Type listType = TypeToken.getParameterized(List.class, Filter.class).getType();
        List<Filter> items = App.gson().fromJson(result, listType);
        return items == null ? Collections.emptyList() : items;
    }

    public String getKey() {
        return key;
    }

    public String getName() {
        return TextUtils.isEmpty(name) ? "" : name;
    }

    public String getInit() {
        return init;
    }

    public List<Value> getValue() {
        return value == null ? Collections.emptyList() : value;
    }

    public String setSelected(String v) {
        getValue().stream().filter(item -> item.equals(Value.create(v))).findFirst().ifPresent(item -> item.setSelected(true));
        return v;
    }

    /**
     * 打选中态：有当前生效值就按它标，同时对规则自己标了底色的那一项也标上。
     *
     * <p>海阔的 chip 常共用同一个基址（{@code hiker://empty#noHistory#@rule=…} 靠参数区分），
     * 只按 v 比会把整排都判成选中 —— 那一排是「首页/分类/榜单」这种 tab 时尤其明显，
     * 用户看到的是「刷新之后选中态全乱了」。
     */
    public void markSelected(String v) {
        // 规则标了底色就以规则为准：新一页回来时，规则记得「现在选的是哪一项」，
        // 而 extends 里可能还留着被规则重置掉的旧维度（点地区后类型被重置回全部）。
        // 规则标的选中项必须「只有一个」才算选中态：一项以上说明那是规则给整排上的配色
        // （影视的 电影/剧集/综艺/动漫 全带底色），照着标就会整排都是选中。
        int ruleOn = 0;
        for (Value item : getValue()) if (item.isRuleSelected()) ruleOn++;
        boolean hasRule = ruleOn == 1;
        boolean any = false;
        for (Value item : getValue()) {
            boolean on = hasRule ? item.isRuleSelected() : (!TextUtils.isEmpty(v) && item.equals(Value.create(v)));
            item.setSelected(on);
            any |= on;
        }
        if (any) return;
        // 规则没标、extends 里也没有能对上的值：保留「全部/第一项」作为选中，别让整组空着。
        if (!getValue().isEmpty()) getValue().get(0).setSelected(true);
    }

    public Filter check() {
        Iterables.removeIf(getValue(), Predicates.isNull());
        return this;
    }

    public Filter copy() {
        Filter copy = new Filter();
        copy.key = this.key;
        copy.name = this.name;
        copy.init = this.init;
        copy.value = new ArrayList<>();
        getValue().forEach(item -> copy.value.add(item.copy()));
        return copy;
    }

    public Filter trans() {
        if (Trans.pass()) return this;
        getValue().forEach(Value::trans);
        return this;
    }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel dest, int flags) {
        dest.writeString(this.key);
        dest.writeString(this.name);
        dest.writeString(this.init);
        dest.writeList(this.value);
    }

    public static final Creator<Filter> CREATOR = new Creator<>() {
        @Override
        public Filter createFromParcel(Parcel source) {
            return new Filter(source);
        }

        @Override
        public Filter[] newArray(int size) {
            return new Filter[size];
        }
    };
}
