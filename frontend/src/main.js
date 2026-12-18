import { createApp } from 'vue'
import {
  ElAlert, ElAvatar, ElButton, ElCheckbox, ElConfigProvider, ElDatePicker, ElDialog,
  ElDrawer, ElDropdown, ElDropdownItem, ElDropdownMenu, ElEmpty, ElForm, ElFormItem,
  ElIcon, ElInput, ElInputNumber, ElLoading, ElOption, ElProgress, ElRadio,
  ElRadioButton, ElRadioGroup, ElSegmented, ElSelect, ElSwitch, ElTabPane, ElTable,
  ElTableColumn, ElTabs, ElTag
} from 'element-plus'
import 'element-plus/dist/index.css'
import {
  ArrowDown, Calendar, Clock, Close, DataBoard, Edit, Grid, Key, Lock, Monitor,
  Phone, Plus, Refresh, Search, Star, SwitchButton, Tickets, Trophy, User,
  UserFilled, View, Warning
} from '@element-plus/icons-vue'
import './styles/theme.css'
import App from './App.vue'

const app = createApp(App)

;[
  ElAlert, ElAvatar, ElButton, ElCheckbox, ElConfigProvider, ElDatePicker, ElDialog,
  ElDrawer, ElDropdown, ElDropdownItem, ElDropdownMenu, ElEmpty, ElForm, ElFormItem,
  ElIcon, ElInput, ElInputNumber, ElLoading, ElOption, ElProgress, ElRadio,
  ElRadioButton, ElRadioGroup, ElSegmented, ElSelect, ElSwitch, ElTabPane, ElTable,
  ElTableColumn, ElTabs, ElTag
].forEach((c) => app.use(c))

Object.entries({
  ArrowDown, Calendar, Clock, Close, DataBoard, Edit, Grid, Key, Lock, Monitor,
  Phone, Plus, Refresh, Search, Star, SwitchButton, Tickets, Trophy, User,
  UserFilled, View, Warning
}).forEach(([name, icon]) => app.component(name, icon))

app.mount('#app')
