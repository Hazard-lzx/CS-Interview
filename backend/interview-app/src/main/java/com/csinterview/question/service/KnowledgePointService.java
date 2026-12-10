package com.csinterview.question.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.csinterview.common.pojo.question.entity.KnowledgePoint;
import com.csinterview.common.pojo.question.vo.KnowledgePointTreeNodeVO;
import com.csinterview.question.mapper.KnowledgePointMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

    /**
     * 知识点筛选范围：自身 + 全部后代。
     * 题目只挂在叶子知识点上，选中父节点时必须展开，否则会出现“父节点无题、子节点有题”。
     */
    public List<Long> selfAndDescendantIds(Long kpId) {
        if (kpId == null) {
            return List.of();
        }
        KnowledgePoint root = knowledgePointMapper.selectById(kpId);
        if (root == null) {
            return List.of(kpId);
        }
        List<KnowledgePoint> all = knowledgePointMapper.selectList(
                new LambdaQueryWrapper<KnowledgePoint>()
                        .eq(root.getPositionType() != null,
                                KnowledgePoint::getPositionType, root.getPositionType()));
        Map<Long, List<KnowledgePoint>> byParent = all.stream()
                .collect(Collectors.groupingBy(KnowledgePoint::getParentId));
        List<Long> ids = new ArrayList<>();
        collectIds(kpId, byParent, new HashSet<>(), ids);
        return ids;
    }

    private void collectIds(Long id, Map<Long, List<KnowledgePoint>> byParent,
                            Set<Long> visited, List<Long> out) {
        if (!visited.add(id)) {
            return;
        }
        out.add(id);
        for (KnowledgePoint child : byParent.getOrDefault(id, List.of())) {
            collectIds(child.getId(), byParent, visited, out);
        }
    }
}
