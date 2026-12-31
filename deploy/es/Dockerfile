FROM elasticsearch:7.12.1

# 安装与 Elasticsearch 7.12.1 匹配的 IK 中文分词插件
# 项目 SearchConfiguration / ApplicationRunListener 使用 ik_smart / ik_max_word，必须安装。
RUN elasticsearch-plugin install --batch \
    https://release.infinilabs.com/analysis-ik/stable/elasticsearch-analysis-ik-7.12.1.zip
