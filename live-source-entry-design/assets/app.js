// 类型切换交互：三处 mockup（手机弹窗 / TV 弹窗 / 维护网页）
(function () {
  document.querySelectorAll('[data-kindgroup]').forEach(function (group) {
    var scope = group.closest('.m-dialog') || group.closest('.web') || group.parentElement;
    var chips = group.querySelectorAll('[data-kind]');
    chips.forEach(function (chip) {
      chip.addEventListener('click', function () {
        var kind = chip.getAttribute('data-kind');
        chips.forEach(function (c) { c.classList.toggle('on', c === chip); });
        scope.querySelectorAll('[data-fields]').forEach(function (f) {
          f.hidden = f.getAttribute('data-fields') !== kind;
        });
      });
    });
  });
})();
