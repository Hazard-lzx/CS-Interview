package com.csinterview.question.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.csinterview.common.pojo.question.entity.KnowledgePoint;
import com.csinterview.common.pojo.question.vo.KnowledgePointTreeNodeVO;
import com.csinterview.question.mapper.KnowledgePointMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * 知识点树：一次查出岗位全量节点，内存递归组装（约 200 个节点/岗位，无需逐层查库）
 */
@Service
@RequiredArgsConstructor
public class KnowledgePointService {

    private final KnowledgePointMapper knowledgePointMapper;

    public List<KnowledgePointTreeNodeVO> tree(String positionType) {
        List<KnowledgePoint> all = knowledgePointMapper.selectList(
                new LambdaQueryWrapper<KnowledgePoint>()
                        .eq(KnowledgePoint::getPositionType, positionType));

        Map<Long, List<KnowledgePoint>> byParent = all.stream()
                .collect(Collectors.groupingBy(KnowledgePoint::getParentId));

        return buildChildren(0L, byParent);
    }

    private List<KnowledgePointTreeNodeVO> buildChildren(Long parentId,
                                                         Map<Long, List<KnowledgePoint>> byParent) {
        return byParent.getOrDefault(parentId, List.of()).stream()
                .sorted(Comparator.comparing(KnowledgePoint::getSortOrder,
                        Comparator.nullsLast(Comparator.naturalOrder())))
                .map(kp -> {
                    KnowledgePointTreeNodeVO node = new KnowledgePointTreeNodeVO();
                    node.setId(kp.getId());
                    node.setName(kp.getName());
                    node.setDescription(kp.getDescription());
                    node.setSortOrder(kp.getSortOrder());
                    node.setChildren(buildChildren(kp.getId(), byParent));
                    return node;
                })
                .collect(Collectors.toList());
    }
}
